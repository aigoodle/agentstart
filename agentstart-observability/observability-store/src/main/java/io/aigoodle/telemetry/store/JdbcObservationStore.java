package io.aigoodle.telemetry.store;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Tenant-scoped, monotonic snapshot upserts. Batches may be retried safely after a partial failure. */
public final class JdbcObservationStore implements ObservationSink, ObservationQueryService {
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
        if (tenantId == null || tenantId.isBlank() || tenantId.length() > 128)
            throw new IllegalArgumentException("Invalid tenant");
        if (updates == null || updates.isEmpty() || updates.size() > 1000)
            throw new IllegalArgumentException("Batch must contain 1..1000 updates");
        // Validate the entire batch before writing; tenant identity always comes from the authenticated caller.
        for (var update : updates) {
            if (update == null) throw new IllegalArgumentException("Null update");
            Object claimed = update.run().metadata().get("tenant_id");
            if (claimed != null && !tenantId.equals(String.valueOf(claimed)))
                throw new IllegalArgumentException("Tenant mismatch");
        }
        for (var update : updates) upsert(tenantId, update);
    }

    private void upsert(String tenantId, RunUpdate update) {
        RunData original = update.run();
        Map<String, Object> metadata = new LinkedHashMap<>(original.metadata());
        metadata.put("tenant_id", tenantId);
        Map<String, Object> extra = new LinkedHashMap<>(original.extra());
        extra.put("metadata", policy.snapshot(metadata));
        RunData run = new RunData(
                original.id(),
                original.traceId(),
                original.parentRunId(),
                original.dottedOrder(),
                original.name(),
                original.runType(),
                original.startTime(),
                original.endTime(),
                policy.snapshot(original.inputs()),
                policy.snapshot(original.outputs()),
                policy.snapshot(extra),
                original.tags(),
                original.events().stream()
                        .map(e -> new RunEvent(e.name(), e.time(), policy.snapshot(e.kwargs())))
                        .toList(),
                original.error());
        String payload = TelemetryJson.write(run);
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
                        (r, n) -> TelemetryJson.read(r.getString(1), RunData.class),
                        tenantId,
                        id.toString())
                .stream()
                .findFirst();
    }

    public List<RunData> trace(String tenantId, UUID id) {
        return jdbc.query(
                "SELECT payload FROM telemetry_runs WHERE tenant_id=? AND trace_id=? ORDER BY dotted_order",
                (r, n) -> TelemetryJson.read(r.getString(1), RunData.class),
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
                (r, n) -> TelemetryJson.read(r.getString(1), RunData.class),
                args.toArray());
        return new RunPage(items, total == null ? 0 : total, query.limit(), query.offset());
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
