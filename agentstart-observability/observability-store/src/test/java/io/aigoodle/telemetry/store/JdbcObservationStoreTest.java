package io.aigoodle.telemetry.store;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import io.aigoodle.telemetry.otlp.OtlpSnapshotCodec;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.ArrayValue;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.trace.v1.Span;
import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class JdbcObservationStoreTest {
    private final JdbcTemplate jdbc = new JdbcTemplate(
            new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL"));

    JdbcObservationStore store() {
        var store = new JdbcObservationStore(jdbc);
        store.initialize();
        return store;
    }

    private String payload(UUID id) {
        return jdbc.queryForObject(
                "SELECT payload FROM telemetry_runs WHERE tenant_id=? AND id=?", String.class, "t", id.toString());
    }

    private ExportTraceServiceRequest storedRequest(UUID id) throws IOException {
        String payload = payload(id);
        assertThat(payload).startsWith("otlp:");
        var request =
                ExportTraceServiceRequest.parseFrom(Base64.getDecoder().decode(payload.substring("otlp:".length())));
        assertThat(OtlpSnapshotCodec.decode(request)).hasSize(1);
        return request;
    }

    @Test
    void supportsOutOfOrderDuplicateUpdatesIsolationPaginationAndFullPayload() {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var run = tracer.start(
                "workflow",
                RunType.chain,
                Map.of("query", "x".repeat(150000)),
                Map.of("tenant_id", "t", "app_id", "app"));
        run.outputs(Map.of("text", "output"));
        run.success();
        store.ingest("t", List.of(updates.getLast()));
        store.ingest("t", updates);
        store.ingest("t", updates);
        var found = store.find("t", run.context().runId()).orElseThrow();
        assertThat(found.endTime()).isNotNull();
        assertThat(found.inputs().get("query")).isEqualTo("x".repeat(150000));
        assertThat(store.find("other", found.id())).isEmpty();
        assertThat(store.query(new RunQuery("t", "app", null, null, null, true, 1, 0))
                        .total())
                .isEqualTo(1);
        assertThat(store.trace("other", found.traceId())).isEmpty();
        assertThatThrownBy(() -> store.ingest("other", updates)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesBatchBeforeWriting() {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        tracer.start("t", RunType.chain, Map.of(), Map.of("tenant_id", "t"));
        tracer.start("wrong", RunType.chain, Map.of(), Map.of("tenant_id", "other"));
        assertThatThrownBy(() -> store.ingest("t", updates)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.query(new RunQuery("t", null, null, null, null, false, 10, 0))
                        .total())
                .isZero();
    }

    @Test
    void replaysRunningThenFinalSnapshotsWithWireIdsAndServicePerResource() throws IOException {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var root = tracer.start(
                "workflow", RunType.chain, Map.of(), Map.of("tenant_id", "t", "app_id", "app", "conversation_id", "c"));
        ObservationRun child;
        try (var ignored = ObservationContext.open(root.context())) {
            child = tracer.start("chat", RunType.llm, Map.of("prompt", "hello"), Map.of());
        }
        child.parameters(Map.of("temperature", 0.3));
        child.event("token", Map.of("text", "first"));
        var opening = combine(updates.getFirst(), updates.getLast());
        store.ingestOtlp("t", opening);
        var rootId = root.context().runId();
        var childId = child.context().runId();
        assertThat(store.find("t", rootId).orElseThrow().endTime()).isNull();
        assertThat(store.query(new RunQuery("t", "app", rootId, "c", "running", false, 10, 0))
                        .total())
                .isEqualTo(2);
        child.outputs(Map.of("content", "result"));
        child.success();
        var childDone = updates.getLast();
        root.success();
        var closing = combine(updates.getLast(), childDone);
        store.ingestOtlp("t", closing);
        store.ingestOtlp("t", opening);
        store.ingestOtlp("t", closing);

        var rootRequest = storedRequest(rootId);
        var childRequest = storedRequest(childId);
        assertThat(OtlpSnapshotCodec.serviceName(rootRequest)).isEqualTo("gateway");
        assertThat(OtlpSnapshotCodec.serviceName(childRequest)).isEqualTo("worker");
        var childUpdate = OtlpSnapshotCodec.decode(childRequest).getFirst();
        assertThat(childUpdate.revision()).isEqualTo(childDone.revision());
        assertThat(childUpdate.eventId()).isEqualTo(childDone.eventId());
        var parent = rootRequest.getResourceSpans(0).getScopeSpans(0).getSpans(0);
        var span = childRequest.getResourceSpans(0).getScopeSpans(0).getSpans(0);
        assertThat(span.getParentSpanId()).isEqualTo(parent.getSpanId());
        assertThat(span.getTraceId()).isEqualTo(parent.getTraceId());
        var trace = store.trace("t", rootId);
        assertThat(trace).extracting(RunData::id).containsExactly(rootId, childId);
        var found = trace.getLast();
        assertThat(found.metadata())
                .containsEntry("otel.trace_id", rootId.toString().replace("-", ""))
                .containsEntry(
                        "otel.span_id",
                        HexFormat.of().formatHex(span.getSpanId().toByteArray()));
        assertThat(found.parentRunId()).isEqualTo(rootId);
        assertThat(found.events()).isEqualTo(childDone.run().events());
        assertThat(found.outputs()).containsEntry("content", "result");
        assertThat(found.extra()).containsEntry("invocation_params", Map.of("temperature", 0.3));
        assertThat(store.find("t", childId)).contains(found);
        assertThat(store.query(new RunQuery("t", "app", rootId, "c", "success", true, 10, 0))
                        .items())
                .containsExactly(trace.getFirst());
        assertThat(store.trace("other", rootId)).isEmpty();
    }

    @Test
    void reconstructsAndRedactsUntrustedOtlpBeforeStorage() throws IOException {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var run = tracer.start("workflow", RunType.chain, Map.of(), Map.of("otel.span_id", "spoofed"));
        var request = OtlpSnapshotCodec.encode("api", updates).toBuilder();
        var span = request.getResourceSpansBuilder(0).getScopeSpansBuilder(0).getSpansBuilder(0);
        span.addAttributes(KeyValue.newBuilder()
                .setKey("agentstart.inputs")
                .setValue(AnyValue.newBuilder()
                        .setStringValue(TelemetryJson.write(
                                Map.of("nested", Map.of("api_key", "untrusted-value"), "query", "hello")))));
        span.addAttributes(KeyValue.newBuilder()
                .setKey("authorization")
                .setValue(AnyValue.newBuilder().setStringValue("untrusted-header")));
        store.ingestOtlp("t", request.build());
        var id = run.context().runId();
        var stored = storedRequest(id);
        assertThat(stored.toString()).doesNotContain("untrusted-value", "untrusted-header", "spoofed");
        var result = store.find("t", id).orElseThrow();
        assertThat(result.inputs())
                .containsEntry("nested", Map.of("api_key", "[REDACTED]"))
                .containsEntry("query", "hello");
        assertThat(result.metadata()).containsEntry("tenant_id", "t");
        assertThat(result.metadata().get("otel.span_id").toString()).matches("[0-9a-f]{16}");
    }

    @Test
    void validatesEveryResourceAndTenantBeforeWritingAndAcceptsEmptyOtlp() {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        tracer.start("valid", RunType.chain, Map.of(), Map.of("tenant_id", "t"));
        tracer.start("other", RunType.chain, Map.of(), Map.of("tenant_id", "other"));
        var mixed = combine(updates.getFirst(), updates.getLast());
        assertThatThrownBy(() -> store.ingestOtlp("t", mixed)).isInstanceOf(IllegalArgumentException.class);
        var forged = combine(updates.getFirst(), updates.getFirst()).toBuilder();
        forged.getResourceSpansBuilder(1)
                .getResourceBuilder()
                .addAttributes(KeyValue.newBuilder()
                        .setKey("agentstart.tenant_id")
                        .setValue(AnyValue.newBuilder().setStringValue("other")));
        assertThatThrownBy(() -> store.ingestOtlp("t", forged.build())).isInstanceOf(IllegalArgumentException.class);
        var invalid = mixed.toBuilder();
        invalid.getResourceSpansBuilder(1).getScopeSpansBuilder(0).setSpans(0, Span.getDefaultInstance());
        assertThatThrownBy(() -> store.ingestOtlp("t", invalid.build())).isInstanceOf(IllegalArgumentException.class);
        var excessive = ExportTraceServiceRequest.newBuilder()
                .addAllResourceSpans(Collections.nCopies(1001, mixed.getResourceSpans(0)))
                .build();
        assertThatThrownBy(() -> store.ingestOtlp("t", excessive)).isInstanceOf(IllegalArgumentException.class);
        store.ingestOtlp("t", ExportTraceServiceRequest.getDefaultInstance());
        store.ingestOtlp("t", OtlpSnapshotCodec.encode("empty", List.of()));
        assertThatThrownBy(() -> store.ingestOtlp("", ExportTraceServiceRequest.getDefaultInstance()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM telemetry_runs", Long.class))
                .isZero();
    }

    @Test
    void keepsFailureDetailAndTagsWhenPersistingACompleteSnapshot() {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var run = tracer.start("tool", RunType.tool, Map.of(), Map.of("tenant_id", "t"));
        run.event("retry", Map.of("attempt", 2));
        run.end("failed", "exhausted retries");
        var request = OtlpSnapshotCodec.encode("api", List.of(updates.getLast())).toBuilder();
        var tags = ArrayValue.newBuilder().addValues(AnyValue.newBuilder().setStringValue("important"));
        request.getResourceSpansBuilder(0)
                .getScopeSpansBuilder(0)
                .getSpansBuilder(0)
                .addAttributes(KeyValue.newBuilder()
                        .setKey("agentstart.tags")
                        .setValue(AnyValue.newBuilder().setArrayValue(tags)));
        store.ingestOtlp("t", request.build());
        var result = store.find("t", run.context().runId()).orElseThrow();
        assertThat(result.error()).isEqualTo("exhausted retries");
        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.events()).isEqualTo(updates.getLast().run().events());
        assertThat(result.tags()).containsExactly("important");
    }

    @Test
    void readsLegacyJsonUntilANewerRevisionReplacesIt() throws IOException {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var run = tracer.start("older", RunType.chain, Map.of("query", "hello"), Map.of("tenant_id", "t"));
        store.ingest("t", updates);
        var original = updates.getFirst().run();
        String legacy = TelemetryJson.write(original);
        jdbc.update("UPDATE telemetry_runs SET payload=? WHERE tenant_id=?", legacy, "t");
        assertThat(store.find("t", original.id())).contains(original);
        assertThat(store.trace("t", original.id())).containsExactly(original);
        assertThat(store.query(new RunQuery("t", null, null, null, null, true, 10, 0))
                        .items())
                .containsExactly(original);
        store.ingestOtlp("t", OtlpSnapshotCodec.encode("retry", updates));
        assertThat(payload(original.id())).isEqualTo(legacy);
        run.success();
        store.accept(List.of(updates.getLast()));
        assertThat(OtlpSnapshotCodec.serviceName(storedRequest(original.id()))).isEqualTo("agentstart");
        assertThat(store.find("t", original.id()).orElseThrow().status()).isEqualTo("success");
    }

    private static ExportTraceServiceRequest combine(RunUpdate first, RunUpdate second) {
        return OtlpSnapshotCodec.encode("gateway", List.of(first)).toBuilder()
                .addAllResourceSpans(
                        OtlpSnapshotCodec.encode("worker", List.of(second)).getResourceSpansList())
                .build();
    }
}
