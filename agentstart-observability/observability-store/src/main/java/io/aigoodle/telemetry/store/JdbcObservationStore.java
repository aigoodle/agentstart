package io.aigoodle.telemetry.store;

import com.google.protobuf.InvalidProtocolBufferException;
import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import io.aigoodle.telemetry.otlp.OtlpSnapshotCodec;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Tenant-scoped, monotonic snapshot upserts. Batches may be retried safely after a partial failure. */
public final class JdbcObservationStore implements ObservationRepository {
    private static final String OTLP_PREFIX = "otlp:";
    private static final int MAX_UPDATES = 1000;
    private static final java.time.format.DateTimeFormatter TIME =
            new java.time.format.DateTimeFormatterBuilder().appendInstant(9).toFormatter();
    private final JdbcTemplate jdbc;
    private final PayloadPolicy policy = new PayloadPolicy();

    public JdbcObservationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void initialize() {
        jdbc.execute(
                "CREATE TABLE IF NOT EXISTS telemetry_runs (tenant_id VARCHAR(128) NOT NULL,id VARCHAR(36) NOT NULL,trace_id VARCHAR(36) NOT NULL,parent_run_id VARCHAR(36),app_id VARCHAR(128),conversation_id VARCHAR(256),dotted_order VARCHAR(8192) NOT NULL,run_type VARCHAR(32) NOT NULL,status VARCHAR(32) NOT NULL,start_time VARCHAR(40) NOT NULL,end_time VARCHAR(40),revision BIGINT NOT NULL,payload TEXT NOT NULL,PRIMARY KEY(tenant_id,id))");
        jdbc.execute("CREATE INDEX IF NOT EXISTS telemetry_runs_trace ON telemetry_runs(tenant_id,trace_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS telemetry_runs_app ON telemetry_runs(tenant_id,app_id,start_time)");
    }

    public void accept(List<RunUpdate> updates) {
        for (RunUpdate update : updates) {
            Object tenant = update.run().metadata().get("tenant_id");
            if (tenant == null || String.valueOf(tenant).isBlank())
                throw new IllegalArgumentException("tenant_id is required");
            ingest(String.valueOf(tenant), List.of(update));
        }
    }

    public void ingest(String tenantId, List<RunUpdate> updates) {
        validateTenant(tenantId);
        if (updates == null || updates.isEmpty() || updates.size() > MAX_UPDATES)
            throw new IllegalArgumentException("Batch must contain 1..1000 updates");
        for (var update : updates) validateUpdate(tenantId, update);
        for (var update : updates) upsert(tenantId, "agentstart", update);
    }

    /** Validate all resources before writing. Empty OTLP requests are successful no-ops. */
    public void ingestOtlp(String tenantId, ExportTraceServiceRequest request) {
        validateTenant(tenantId);
        if (request == null) throw new IllegalArgumentException("Missing OTLP request");
        long count = request.getResourceSpansList().stream()
                .flatMap(resource -> resource.getScopeSpansList().stream())
                .mapToLong(scope -> scope.getSpansCount())
                .sum();
        if (count == 0) return;
        if (count > MAX_UPDATES) throw new IllegalArgumentException("Too many spans");
        record Snapshot(String serviceName, RunUpdate update) {}
        List<Snapshot> snapshots = new ArrayList<>((int) count);
        for (var resource : request.getResourceSpansList()) {
            for (var attr : resource.getResource().getAttributesList()) {
                if ("agentstart.tenant_id".equals(attr.getKey())
                        && !tenantId.equals(attr.getValue().getStringValue()))
                    throw new IllegalArgumentException("Tenant mismatch");
            }
            var batch = ExportTraceServiceRequest.newBuilder()
                    .addResourceSpans(resource)
                    .build();
            String serviceName = OtlpSnapshotCodec.serviceName(batch);
            for (var update : OtlpSnapshotCodec.decode(batch)) {
                validateUpdate(tenantId, update);
                snapshots.add(new Snapshot(serviceName, update));
            }
        }
        if (snapshots.size() != count) throw new IllegalArgumentException("Missing run snapshots");
        for (var snapshot : snapshots) upsert(tenantId, snapshot.serviceName(), snapshot.update());
    }

    private static void validateTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank() || tenantId.length() > 128)
            throw new IllegalArgumentException("Invalid tenant");
    }

    private static void validateUpdate(String tenantId, RunUpdate update) {
        if (update == null) throw new IllegalArgumentException("Null update");
        Object claimed = update.run().metadata().get("tenant_id");
        if (claimed != null && !tenantId.equals(String.valueOf(claimed)))
            throw new IllegalArgumentException("Tenant mismatch");
    }

    private void upsert(String tenantId, String serviceName, RunUpdate update) {
        RunData original = update.run();
        Map<String, Object> metadata = new LinkedHashMap<>(original.metadata());
        metadata.put("tenant_id", tenantId);
        metadata.remove("otel.trace_id");
        metadata.remove("otel.span_id");
        Map<String, Object> extra = new LinkedHashMap<>(original.extra());
        extra.put("metadata", metadata);
        RunData run = withContent(
                original,
                policy.snapshot(original.inputs()),
                policy.snapshot(original.outputs()),
                policy.snapshot(extra),
                original.events().stream()
                        .map(e -> new RunEvent(e.name(), e.time(), policy.snapshot(e.kwargs())))
                        .toList());
        // Persist only canonical, redacted fields, never arbitrary wire attributes from a caller.
        var safeUpdate = new RunUpdate(update.eventId(), update.revision(), run);
        var request = OtlpSnapshotCodec.encode(serviceName, List.of(safeUpdate));
        String payload = OTLP_PREFIX + Base64.getEncoder().encodeToString(request.toByteArray());
        String id = run.id().toString();
        if (updateExisting(tenantId, update, run, payload) > 0) return;
        var existing = find(tenantId, run.id());
        if (existing.isPresent()) {
            RunData current = existing.get();
            if (!current.traceId().equals(run.traceId())
                    || !java.util.Objects.equals(current.parentRunId(), run.parentRunId())
                    || !current.dottedOrder().equals(run.dottedOrder())
                    || !current.startTime().equals(run.startTime())
                    || current.runType() != run.runType())
                throw new IllegalArgumentException("Run identity is immutable");
            return;
        }
        try {
            jdbc.update(
                    "INSERT INTO telemetry_runs(tenant_id,id,trace_id,parent_run_id,app_id,conversation_id,dotted_order,run_type,status,start_time,end_time,revision,payload) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    tenantId,
                    id,
                    run.traceId().toString(),
                    run.parentRunId() == null ? null : run.parentRunId().toString(),
                    string(metadata.get("app_id")),
                    string(metadata.get("conversation_id")),
                    run.dottedOrder(),
                    run.runType().name(),
                    run.status(),
                    TIME.format(run.startTime()),
                    run.endTime() == null ? null : TIME.format(run.endTime()),
                    update.revision(),
                    payload);
        } catch (DuplicateKeyException race) {
            updateExisting(tenantId, update, run, payload);
        }
    }

    private int updateExisting(String tenantId, RunUpdate update, RunData run, String payload) {
        return jdbc.update(
                "UPDATE telemetry_runs SET app_id=?,conversation_id=?,status=?,end_time=?,revision=?,payload=? WHERE tenant_id=? AND id=? AND trace_id=? AND dotted_order=? AND start_time=? AND run_type=? AND revision<?",
                string(run.metadata().get("app_id")),
                string(run.metadata().get("conversation_id")),
                run.status(),
                run.endTime() == null ? null : TIME.format(run.endTime()),
                update.revision(),
                payload,
                tenantId,
                run.id().toString(),
                run.traceId().toString(),
                run.dottedOrder(),
                TIME.format(run.startTime()),
                run.runType().name(),
                update.revision());
    }

    public Optional<RunData> find(String tenantId, UUID id) {
        return jdbc
                .query(
                        "SELECT payload FROM telemetry_runs WHERE tenant_id=? AND id=?",
                        (r, n) -> readPayload(r.getString(1)),
                        tenantId,
                        id.toString())
                .stream()
                .findFirst();
    }

    public List<RunData> trace(String tenantId, UUID id) {
        return jdbc.query(
                "SELECT payload FROM telemetry_runs WHERE tenant_id=? AND trace_id=? ORDER BY dotted_order",
                (r, n) -> readPayload(r.getString(1)),
                tenantId,
                id.toString());
    }

    public RunPage query(RunQuery query) {
        StringBuilder where = new StringBuilder(" WHERE tenant_id=?");
        List<Object> args = new ArrayList<>();
        args.add(query.tenantId());
        filter(where, args, "app_id", query.appId());
        filter(where, args, "conversation_id", query.conversationId());
        filter(where, args, "trace_id", query.traceId());
        filter(where, args, "status", query.status());
        if (query.rootsOnly()) where.append(" AND parent_run_id IS NULL");
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM telemetry_runs" + where, Long.class, args.toArray());
        args.add(query.limit());
        args.add(query.offset());
        var items = jdbc.query(
                "SELECT payload FROM telemetry_runs" + where + " ORDER BY start_time DESC,id DESC LIMIT ? OFFSET ?",
                (r, n) -> readPayload(r.getString(1)),
                args.toArray());
        return new RunPage(items, total == null ? 0 : total, query.limit(), query.offset());
    }

    private static RunData readPayload(String payload) {
        if (!payload.startsWith(OTLP_PREFIX)) return TelemetryJson.read(payload, RunData.class);
        try {
            var bytes = Base64.getDecoder().decode(payload.substring(OTLP_PREFIX.length()));
            var request = ExportTraceServiceRequest.parseFrom(bytes);
            var updates = OtlpSnapshotCodec.decode(request);
            if (updates.size() != 1) throw new IllegalArgumentException("Expected one run per OTLP record");
            var run = updates.getFirst().run();
            var span = request.getResourceSpans(0).getScopeSpans(0).getSpans(0);
            var metadata = new LinkedHashMap<>(run.metadata());
            metadata.put(
                    "otel.trace_id", HexFormat.of().formatHex(span.getTraceId().toByteArray()));
            metadata.put(
                    "otel.span_id", HexFormat.of().formatHex(span.getSpanId().toByteArray()));
            var extra = new LinkedHashMap<>(run.extra());
            extra.put("metadata", metadata);
            return withContent(run, run.inputs(), run.outputs(), extra, run.events());
        } catch (InvalidProtocolBufferException error) {
            throw new IllegalArgumentException("Cannot decode stored OTLP record", error);
        }
    }

    private static RunData withContent(
            RunData run,
            Map<String, Object> inputs,
            Map<String, Object> outputs,
            Map<String, Object> extra,
            List<RunEvent> events) {
        return new RunData(
                run.id(),
                run.traceId(),
                run.parentRunId(),
                run.dottedOrder(),
                run.name(),
                run.runType(),
                run.startTime(),
                run.endTime(),
                inputs,
                outputs,
                extra,
                run.tags(),
                events,
                run.error());
    }

    public int deleteBefore(String tenantId, java.time.Instant before) {
        return jdbc.update(
                "DELETE FROM telemetry_runs WHERE tenant_id=? AND end_time IS NOT NULL AND end_time<?",
                tenantId,
                TIME.format(before));
    }

    private static void filter(StringBuilder sql, List<Object> args, String key, Object value) {
        if (value != null && !value.toString().isBlank()) {
            sql.append(" AND ").append(key).append("=?");
            args.add(value.toString());
        }
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }
}
