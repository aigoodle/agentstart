package io.aigoodle.telemetry.otlp;

import com.google.protobuf.ByteString;
import io.aigoodle.telemetry.api.RunData;
import io.aigoodle.telemetry.api.RunType;
import io.aigoodle.telemetry.core.PayloadPolicy;
import io.aigoodle.telemetry.core.TelemetryJson;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.trace.v1.*;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.*;

/** Stable mapping from the internal UUID run tree to OTLP wire IDs. No second trace is started. */
final class OtlpSpans {
    static final Set<String> IDS = Set.of(
            "tenant_id",
            "app_id",
            "resource_app_id",
            "workflow_id",
            "workflow_run_id",
            "workflow_execution_id",
            "agent_run_id",
            "node_id",
            "node_type",
            "attempt",
            "iteration_index",
            "resumed",
            "graph_version");
    static final List<String> PARAMS =
            List.of("temperature", "top_p", "top_k", "max_tokens", "frequency_penalty", "presence_penalty", "seed");
    private static final Set<String> ERRORS = Set.of("failed", "error", "timed_out", "timeout");
    private static final PayloadPolicy POLICY = new PayloadPolicy();

    private OtlpSpans() {}

    static byte[] batch(String serviceName, List<Span> spans) {
        return request(serviceName, spans).toByteArray();
    }

    static ExportTraceServiceRequest request(String serviceName, List<Span> spans) {
        var scope = ScopeSpans.newBuilder()
                .setScope(InstrumentationScope.newBuilder().setName("io.aigoodle.telemetry"))
                .addAllSpans(spans);
        var resource = Resource.newBuilder().addAttributes(attribute("service.name", serviceName));
        return ExportTraceServiceRequest.newBuilder()
                .addResourceSpans(
                        ResourceSpans.newBuilder().setResource(resource).addScopeSpans(scope))
                .build();
    }

    static Span map(RunData run) {
        var metadata = run.metadata();
        var trace = run.traceId();
        var traceId = ByteBuffer.allocate(16)
                .putLong(trace.getMostSignificantBits())
                .putLong(trace.getLeastSignificantBits());
        var span = Span.newBuilder()
                .setTraceId(ByteString.copyFrom(traceId.array()))
                .setSpanId(spanId(run.id()))
                .setName(run.name())
                .setKind(Span.SpanKind.SPAN_KIND_INTERNAL)
                .setStartTimeUnixNano(nanos(run.startTime()));
        // Running snapshots travel only to revision-aware repositories. Their end is still unknown.
        if (run.endTime() != null) span.setEndTimeUnixNano(nanos(run.endTime()));
        if (run.parentRunId() != null) span.setParentSpanId(spanId(run.parentRunId()));
        put(span, "agentstart.run_id", run.id());
        put(span, "agentstart.run_type", run.runType().name());
        put(span, "agentstart.status", run.status());
        for (String key : IDS) put(span, "agentstart." + key, metadata.get(key));
        put(span, "gen_ai.conversation.id", metadata.get("conversation_id"));
        if (ERRORS.contains(run.status())) {
            // Exceptions can include vendor responses and user data. Export a bounded classification only.
            span.setStatus(Status.newBuilder().setCode(Status.StatusCode.STATUS_CODE_ERROR));
            put(span, "error.type", run.status());
        }
        for (var event : run.events()) {
            span.addEvents(Span.Event.newBuilder().setName(event.name()).setTimeUnixNano(nanos(event.time())));
        }
        switch (run.runType()) {
            case llm, embedding -> model(span, run, metadata);
            case tool -> {
                operation(span, "execute_tool", run.name());
                put(span, "gen_ai.tool.name", run.name());
            }
            case retriever -> {
                span.setKind(Span.SpanKind.SPAN_KIND_CLIENT);
                operation(span, "retrieval", run.name());
            }
            case chain -> {
                if (run.name().startsWith("agent/") || run.name().equals("agent.resume")) {
                    var name = run.name().replaceFirst("^agent/", "");
                    operation(span, "invoke_agent", name);
                    put(span, "gen_ai.agent.id", metadata.getOrDefault("resource_app_id", metadata.get("app_id")));
                    put(span, "gen_ai.agent.name", name);
                } else if (run.name().equals("workflow")) {
                    operation(span, "invoke_workflow", Objects.toString(metadata.get("workflow_id"), ""));
                }
            }
            default -> {
                /* Internal parser and prompt spans keep their native names. */
            }
        }
        return span.build();
    }

    static Span external(Span base, RunData run, OtlpDestination destination) {
        var span = base.toBuilder();
        if (destination.config.capture(false)) {
            if (run.runType() == RunType.llm && run.inputs().get("messages") instanceof List<?> messages) {
                messages(span, messages, run.outputs().get("content"));
            } else {
                content(span, "input.value", run.inputs());
                content(span, "output.value", run.outputs());
            }
        }
        destination.decorate(span, run);
        return span.build();
    }

    private static void model(Span.Builder span, RunData run, Map<String, Object> metadata) {
        String model = Objects.toString(metadata.get("model_name"), run.name());
        span.setKind(Span.SpanKind.SPAN_KIND_CLIENT);
        String type = run.runType() == RunType.embedding
                ? "embeddings"
                : "IMAGE".equals(metadata.get("model_type")) ? "generate_content" : "chat";
        operation(span, type, model);
        put(span, "gen_ai.provider.name", metadata.get("provider"));
        put(span, "gen_ai.request.model", model);
        put(span, "gen_ai.response.model", metadata.get("response_model"));
        if (metadata.get("finish_reason") instanceof String reason && reason.matches("[a-zA-Z0-9_-]{1,64}"))
            put(span, "gen_ai.response.finish_reasons", List.of(reason.toLowerCase(Locale.ROOT)));
        if (metadata.get("first_token_ms") instanceof Number ms)
            put(span, "gen_ai.response.time_to_first_chunk", ms.doubleValue() / 1000d);
        if (run.extra().get("invocation_params") instanceof Map<?, ?> params)
            for (var key : PARAMS) {
                Object value = params.get(key);
                if (value instanceof Number) put(span, "gen_ai.request." + key, value);
            }
        Object data = run.outputs().getOrDefault("usage_metadata", metadata.get("usage"));
        if (data instanceof Map<?, ?> usage) {
            usage(span, usage, "input_tokens", "input_tokens", "inputTokens");
            usage(span, usage, "output_tokens", "output_tokens", "outputTokens");
            usage(span, usage, "cache_read.input_tokens", "cached_tokens", "cachedTokens");
            usage(span, usage, "cache_write.input_tokens", "cache_creation_tokens", "cacheCreationTokens");
            usage(span, usage, "reasoning.output_tokens", "reasoning_tokens", "reasoningTokens");
        }
    }

    private static void usage(Span.Builder span, Map<?, ?> usage, String attr, String key, String alias) {
        var value = usage.containsKey(key) ? usage.get(key) : usage.get(alias);
        if (value instanceof Number count && count.longValue() >= 0)
            put(span, "gen_ai.usage." + attr, count.longValue());
    }

    // Only text is opt-in. Do not copy tool arguments, message metadata, thinking blocks or media.
    private static void messages(Span.Builder span, List<?> input, Object output) {
        List<Object> messages = new ArrayList<>();
        for (Object item : input) {
            if (!(item instanceof Map<?, ?> message)) continue;
            String role = Objects.toString(message.get("role"), "").toLowerCase(Locale.ROOT);
            if (!Set.of("user", "assistant", "system", "developer").contains(role)) continue;
            var parts = textParts(message.get("content"));
            if (!parts.isEmpty()) messages.add(Map.of("role", role, "parts", parts));
        }
        messageAttribute(span, "gen_ai.input.messages", messages);
        var parts = textParts(output);
        if (!parts.isEmpty())
            messageAttribute(span, "gen_ai.output.messages", List.of(Map.of("role", "assistant", "parts", parts)));
    }

    private static List<?> textParts(Object content) {
        var text = new StringBuilder();
        if (content instanceof String value) text.append(value);
        if (content instanceof List<?> blocks) {
            for (Object block : blocks) {
                if (block instanceof Map<?, ?> data
                        && "text".equalsIgnoreCase(Objects.toString(data.get("type"), "text"))
                        && data.get("text") instanceof String fragment) text.append(fragment);
            }
        }
        return text.isEmpty() ? List.of() : List.of(Map.of("type", "text", "content", text.toString()));
    }

    private static void messageAttribute(Span.Builder span, String key, List<?> value) {
        if (value.isEmpty()) return;
        var attribute = attribute(key, value);
        if (attribute.getSerializedSize() <= 8192) span.addAttributes(attribute);
        else put(span, "agentstart." + key + ".omitted", true);
    }

    private static void content(Span.Builder span, String key, Map<String, Object> value) {
        String json = TelemetryJson.write(POLICY.snapshot(value));
        if (json.length() <= 8192) put(span, key, json);
        else put(span, "agentstart." + key + ".omitted", true);
    }

    private static void operation(Span.Builder span, String type, String name) {
        span.setName(name.isBlank() ? type : type + " " + name);
        put(span, "gen_ai.operation.name", type);
    }

    private static long nanos(Instant value) {
        return value.getEpochSecond() * 1_000_000_000L + value.getNano();
    }

    static ByteString spanId(UUID id) {
        // UUIDv7 has timestamp bits at the front. Use the random low bits, also for parent references.
        long low = id.getLeastSignificantBits();
        return ByteString.copyFrom(
                ByteBuffer.allocate(8).putLong(low == 0 ? 1 : low).array());
    }

    static void put(Span.Builder span, String key, Object value) {
        if (value != null) span.addAttributes(attribute(key, value));
    }

    static KeyValue attribute(String key, Object value) {
        return KeyValue.newBuilder().setKey(key).setValue(wireValue(value)).build();
    }

    private static AnyValue wireValue(Object value) {
        var any = AnyValue.newBuilder();
        if (value instanceof List<?> list) {
            var items = ArrayValue.newBuilder();
            list.forEach(item -> items.addValues(wireValue(item)));
            any.setArrayValue(items);
        } else if (value instanceof Map<?, ?> map) {
            var items = KeyValueList.newBuilder();
            map.forEach((key, item) -> items.addValues(attribute(key.toString(), item)));
            any.setKvlistValue(items);
        } else if (value instanceof Boolean b) any.setBoolValue(b);
        else if (value instanceof Double || value instanceof Float) any.setDoubleValue(((Number) value).doubleValue());
        else if (value instanceof Number n) any.setIntValue(n.longValue());
        else any.setStringValue(value.toString());
        return any.build();
    }
}
