package io.aigoodle.telemetry.otlp;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.PayloadPolicy;
import io.aigoodle.telemetry.core.TelemetryJson;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.*;
import io.opentelemetry.proto.trace.v1.Span;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.*;

/**
 * OTLP profile for revision-aware AgentStart repositories. Identity, timing, parentage, events and
 * GenAI fields live on the normal OTLP span. Private attributes preserve application detail without
 * passing it through the shared span used by third parties.
 */
public final class OtlpSnapshotCodec {
    private static final String PREFIX = "agentstart.";
    private static final PayloadPolicy POLICY = new PayloadPolicy();

    private OtlpSnapshotCodec() {}

    public static ExportTraceServiceRequest batch(String serviceName, List<Span> spans) {
        return OtlpSpans.request(serviceName, spans);
    }

    public static ExportTraceServiceRequest encode(String serviceName, List<RunUpdate> updates) {
        return OtlpSpans.request(
                serviceName,
                updates.stream().map(u -> snapshot(shared(u), u, true)).toList());
    }

    public static Span shared(RunUpdate update) {
        RunData run = update.run();
        Span.Builder span = OtlpSpans.map(run).toBuilder();
        put(span, "revision", update.revision());
        put(span, "event_id", update.eventId());
        put(span, "parent_run_id", run.parentRunId());
        put(span, "dotted_order", run.dottedOrder());
        put(span, "name", run.name());
        if (run.endTime() == null) {
            // This is the observed interval so far. Only a final revision closes the logical run.
            put(span, "open", true);
            long end = span.getStartTimeUnixNano();
            for (var event : span.getEventsList()) end = Math.max(end, event.getTimeUnixNano());
            span.setEndTimeUnixNano(end);
        }
        return span.build();
    }

    static Span snapshot(Span shared, RunUpdate update, boolean captureContent) {
        if (!captureContent) return shared;
        RunData run = update.run();
        Span.Builder span = shared.toBuilder();
        detail(span, "inputs", run.inputs());
        detail(span, "outputs", run.outputs());
        detail(span, "extra", run.extra());
        if (!run.tags().isEmpty()) put(span, "tags", run.tags());
        put(span, "error", run.error());
        for (int i = 0; i < run.events().size(); i++) {
            var data = run.events().get(i).kwargs();
            if (!data.isEmpty())
                span.getEventsBuilder(i)
                        .addAttributes(
                                OtlpSpans.attribute(PREFIX + "kwargs", TelemetryJson.write(POLICY.snapshot(data))));
        }
        return span.build();
    }

    private static void detail(Span.Builder span, String key, Map<String, Object> value) {
        if (!value.isEmpty()) put(span, key, TelemetryJson.write(POLICY.snapshot(value)));
    }

    private static void put(Span.Builder span, String key, Object value) {
        OtlpSpans.put(span, PREFIX + key, value);
    }

    public static String serviceName(ExportTraceServiceRequest request) {
        for (var resource : request.getResourceSpansList())
            for (var value : resource.getResource().getAttributesList())
                if ("service.name".equals(value.getKey())
                        && !value.getValue().getStringValue().isBlank())
                    return value.getValue().getStringValue();
        return "agentstart";
    }

    public static List<RunUpdate> decode(ExportTraceServiceRequest request) {
        var updates = new ArrayList<RunUpdate>();
        for (var resource : request.getResourceSpansList())
            for (var scope : resource.getScopeSpansList())
                for (var span : scope.getSpansList()) updates.add(read(span));
        return List.copyOf(updates);
    }

    private static RunUpdate read(Span span) {
        var fields = fields(span.getAttributesList());
        UUID id = UUID.fromString(required(fields, "run_id"));
        String parent = text(fields, "parent_run_id");
        UUID parentId = parent == null ? null : UUID.fromString(parent);
        if (span.getTraceId().size() != 16
                || !span.getSpanId().equals(OtlpSpans.spanId(id))
                || (parentId == null
                        ? !span.getParentSpanId().isEmpty()
                        : !span.getParentSpanId().equals(OtlpSpans.spanId(parentId))))
            throw new IllegalArgumentException("Inconsistent OTLP span identity");
        ByteBuffer traceBytes = span.getTraceId().asReadOnlyByteBuffer();
        UUID trace = new UUID(traceBytes.getLong(), traceBytes.getLong());
        var extra = new LinkedHashMap<>(detail(fields, "extra"));
        var metadata = new LinkedHashMap<String, Object>();
        if (extra.get("metadata") instanceof Map<?, ?> source)
            source.forEach((k, v) -> metadata.put(String.valueOf(k), v));
        for (String key : OtlpSpans.IDS) merge(metadata, key, fields.get(PREFIX + key));
        merge(metadata, "agentstart.status", fields.get(PREFIX + "status"));
        merge(metadata, "conversation_id", fields.get("gen_ai.conversation.id"));
        merge(metadata, "provider", fields.get("gen_ai.provider.name"));
        merge(metadata, "model_name", fields.get("gen_ai.request.model"));
        // Keep queryable numeric fields even for a metadata-only destination.
        if (!extra.containsKey("invocation_params")) {
            Map<String, Object> params = new LinkedHashMap<>();
            for (String name : OtlpSpans.PARAMS) merge(params, name, fields.get("gen_ai.request." + name));
            if (!params.isEmpty()) extra.put("invocation_params", params);
        }
        if (!metadata.containsKey("usage")) {
            Map<String, Object> usage = new LinkedHashMap<>();
            for (String key : List.of("input_tokens", "output_tokens"))
                merge(usage, key, fields.get("gen_ai.usage." + key));
            if (!usage.isEmpty()) metadata.put("usage", usage);
        }
        if (!metadata.isEmpty()) extra.put("metadata", metadata);
        List<RunEvent> events = span.getEventsList().stream()
                .map(e -> new RunEvent(
                        e.getName(), instant(e.getTimeUnixNano()), detail(fields(e.getAttributesList()), "kwargs")))
                .toList();
        List<String> tags = field(fields, "tags").getArrayValue().getValuesList().stream()
                .map(AnyValue::getStringValue)
                .toList();
        RunData run = new RunData(
                id,
                trace,
                parentId,
                required(fields, "dotted_order"),
                required(fields, "name"),
                RunType.valueOf(required(fields, "run_type")),
                instant(span.getStartTimeUnixNano()),
                field(fields, "open").getBoolValue() ? null : instant(span.getEndTimeUnixNano()),
                detail(fields, "inputs"),
                detail(fields, "outputs"),
                extra,
                tags,
                events,
                text(fields, "error"));
        return new RunUpdate(
                UUID.fromString(required(fields, "event_id")),
                field(fields, "revision").getIntValue(),
                run);
    }

    private static void merge(Map<String, Object> data, String key, AnyValue field) {
        if (field == null) return;
        Object value =
                switch (field.getValueCase()) {
                    case STRING_VALUE -> field.getStringValue();
                    case INT_VALUE -> field.getIntValue();
                    case BOOL_VALUE -> field.getBoolValue();
                    case DOUBLE_VALUE -> field.getDoubleValue();
                    default -> throw new IllegalArgumentException("Invalid OTLP metadata type");
                };
        Object prior = data.putIfAbsent(key, value);
        if (Set.of("tenant_id", "app_id", "conversation_id", "agentstart.status")
                        .contains(key)
                && (!(value instanceof String) || prior != null && !(prior instanceof String)))
            throw new IllegalArgumentException("Invalid OTLP identity attribute");
        if (prior != null
                && !prior.toString().equals(value.toString())
                && Set.of("tenant_id", "app_id", "conversation_id", "agentstart.status")
                        .contains(key)) throw new IllegalArgumentException("Inconsistent OTLP metadata");
    }

    private static Map<String, AnyValue> fields(List<KeyValue> values) {
        Map<String, AnyValue> result = new HashMap<>();
        for (var entry : values)
            if (result.put(entry.getKey(), entry.getValue()) != null)
                throw new IllegalArgumentException("Duplicate OTLP attribute");
        return result;
    }

    private static AnyValue field(Map<String, AnyValue> fields, String key) {
        return fields.getOrDefault(PREFIX + key, AnyValue.getDefaultInstance());
    }

    private static String text(Map<String, AnyValue> fields, String name) {
        var value = fields.get(PREFIX + name);
        return value == null ? null : value.getStringValue();
    }

    private static String required(Map<String, AnyValue> fields, String name) {
        var value = text(fields, name);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Missing AgentStart OTLP field " + name);
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> detail(Map<String, AnyValue> fields, String key) {
        String json = text(fields, key);
        if (json == null) return Map.of();
        var value = TelemetryJson.read(json, Map.class);
        if (value == null) throw new IllegalArgumentException("Invalid OTLP detail");
        return POLICY.snapshot(value);
    }

    private static Instant instant(long nanos) {
        return Instant.ofEpochSecond(0, nanos);
    }
}
