package io.aigoodle.observability.tracing;

import io.aigoodle.common.context.*;
import io.aigoodle.telemetry.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.*;
import reactor.core.publisher.Flux;

/** Observes the existing model subscription. Never subscribes, blocks, retries or changes response chunks. */
public final class TracingChatModel implements ChatModel {
    private final ChatModel delegate;
    private final ObservationTracer tracer;
    private final String provider, model;
    private io.aigoodle.observability.config.ObservabilityProperties pricing;

    public TracingChatModel withPricing(io.aigoodle.observability.config.ObservabilityProperties pricing) {
        this.pricing = pricing;
        return this;
    }

    public TracingChatModel(ChatModel delegate, ObservationTracer tracer, String provider, String model) {
        this.delegate = delegate;
        this.tracer = tracer;
        this.provider = provider;
        this.model = model;
    }

    public ChatOptions getOptions() {
        return delegate.getOptions();
    }

    public ChatResponse call(Prompt prompt) {
        if (tracer == ObservationTracer.NOOP) return delegate.call(prompt);
        var run = start(prompt);
        try (var scope = ObservationContext.open(run.context())) {
            try {
                ChatResponse response = delegate.call(prompt);
                run.outputs(output(response));
                run.success();
                return response;
            } catch (RuntimeException error) {
                run.failure(error);
                throw error;
            }
        }
    }

    public Flux<ChatResponse> stream(Prompt prompt) {
        if (tracer == ObservationTracer.NOOP) return delegate.stream(prompt);
        TraceContext parent = ObservationContext.current();
        var attribution = ModelExecutionScope.current();
        return Flux.defer(() -> {
            try (var scope = ObservationContext.open(parent)) {
                var run = start(prompt, attribution);
                var first = new AtomicBoolean();
                var ended = new AtomicBoolean();
                var text = new StringBuilder();
                var toolCalls = new java.util.LinkedHashMap<String, Map<String, Object>>();
                var toolCallIds = new java.util.HashMap<Integer, String>();
                var usage = new java.util.concurrent.atomic.AtomicReference<Map<String, Object>>();
                Flux<ChatResponse> source;
                try (var current = ObservationContext.open(run.context())) {
                    source = delegate.stream(prompt);
                } catch (RuntimeException error) {
                    run.failure(error);
                    return Flux.error(error);
                }
                Runnable finish = () -> {
                    Map<String, Object> message = new LinkedHashMap<>();
                    message.put("role", "assistant");
                    synchronized (text) {
                        message.put("content", text.toString());
                    }
                    if (!toolCalls.isEmpty()) message.put("tool_calls", List.copyOf(toolCalls.values()));
                    Map<String, Object> outputs = new LinkedHashMap<>();
                    outputs.put("messages", List.of(message));
                    if (usage.get() != null) outputs.put("usage_metadata", usage.get());
                    run.outputs(outputs);
                };
                return source.doOnNext(chunk -> {
                            if (chunk == null) return;
                            for (var generation : chunk.getResults()) {
                                var message = generation.getOutput();
                                if (message == null) continue;
                                String delta = message.getText();
                                if (delta != null && !delta.isEmpty()) {
                                    if (first.compareAndSet(false, true)) run.event("new_token", Map.of());
                                    synchronized (text) {
                                        text.append(delta);
                                    }
                                }
                                if (message.getToolCalls() != null) {
                                    int index = 0;
                                    for (var call : message.getToolCalls()) {
                                        int position = index++;
                                        String temporary = "index-" + position;
                                        String key =
                                                call.id() == null || call.id().isBlank()
                                                        ? toolCallIds.getOrDefault(position, temporary)
                                                        : call.id();
                                        toolCallIds.put(position, key);
                                        if (!key.equals(temporary) && toolCalls.containsKey(temporary))
                                            toolCalls.put(key, toolCalls.remove(temporary));
                                        Map<String, Object> old = toolCalls.get(key);
                                        Map<String, Object> normalized = toolCall(call);
                                        if (old != null) {
                                            var previous = (Map<?, ?>) old.get("function");
                                            var incoming = (Map<?, ?>) normalized.get("function");
                                            String before = String.valueOf(previous.getOrDefault("arguments", null));
                                            String next = String.valueOf(incoming.getOrDefault("arguments", null));
                                            Map<String, Object> function = new LinkedHashMap<>();
                                            function.put(
                                                    "name",
                                                    incoming.get("name") == null
                                                            ? previous.get("name")
                                                            : incoming.get("name"));
                                            function.put("arguments", next.startsWith(before) ? next : before + next);
                                            normalized.put("function", function);
                                            if (!normalized.containsKey("id") && old.containsKey("id"))
                                                normalized.put("id", old.get("id"));
                                        }
                                        toolCalls.put(key, normalized);
                                    }
                                }
                            }
                            Map<String, Object> actual = usage(chunk);
                            if (actual != null) usage.set(actual);
                        })
                        .doOnComplete(() -> {
                            if (ended.compareAndSet(false, true)) {
                                finish.run();
                                run.success();
                            }
                        })
                        .doOnError(error -> {
                            if (ended.compareAndSet(false, true)) {
                                finish.run();
                                run.failure(error);
                            }
                        })
                        .doOnCancel(() -> {
                            if (ended.compareAndSet(false, true)) {
                                finish.run();
                                run.cancel("Model subscription cancelled");
                            }
                        });
            }
        });
    }

    private ObservationRun start(Prompt prompt) {
        return start(prompt, ModelExecutionScope.current());
    }

    private ObservationRun start(Prompt prompt, ModelExecutionScope.Attribution scope) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("ls_provider", provider);
        metadata.put("ls_model_name", model);
        if (scope != null) {
            metadata.put("tenant_id", scope.tenantId());
            metadata.put("app_id", scope.appId());
            metadata.put("conversation_id", scope.conversationId());
            metadata.put("workflow_execution_id", scope.runId());
            metadata.put("node_id", scope.nodeId());
        } else if (ObservationContext.current() == null) metadata.put("tenant_id", UserContextHolder.currentTenantId());
        if (pricing != null && pricing.getPricing().containsKey(model)) {
            metadata.put("cost_source", "configured_estimate");
            metadata.put("currency", pricing.getCurrency());
        }
        var run = tracer.start(
                provider + "/" + model,
                RunType.llm,
                Map.of(
                        "messages",
                        prompt.getInstructions().stream()
                                .flatMap(TracingChatModel::messages)
                                .toList()),
                metadata);
        var options = prompt.getOptions() == null ? delegate.getOptions() : prompt.getOptions();
        if (options != null) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("model", options.getModel() == null ? model : options.getModel());
            params.put("temperature", options.getTemperature());
            params.put("top_p", options.getTopP());
            params.put("max_tokens", options.getMaxTokens());
            params.put("stop", options.getStopSequences());
            run.parameters(params);
        }
        return run;
    }

    private static java.util.stream.Stream<Map<String, Object>> messages(Message message) {
        if (message instanceof ToolResponseMessage tool)
            return tool.getResponses().stream().map(response -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("role", "tool");
                value.put("tool_call_id", response.id());
                value.put("name", response.name());
                value.put("content", response.responseData());
                return value;
            });
        return java.util.stream.Stream.of(message(message));
    }

    private static Map<String, Object> toolCall(AssistantMessage.ToolCall call) {
        Map<String, Object> value = new LinkedHashMap<>();
        if (call.id() != null) value.put("id", call.id());
        value.put("type", call.type() == null ? "function" : call.type());
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", call.name());
        function.put("arguments", call.arguments() == null ? "" : call.arguments());
        value.put("function", function);
        return value;
    }

    private static Map<String, Object> message(Message message) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("role", message.getMessageType().getValue());
        value.put("content", message.getText());
        if (message instanceof AssistantMessage assistant
                && !assistant.getToolCalls().isEmpty())
            value.put(
                    "tool_calls",
                    assistant.getToolCalls().stream()
                            .map(TracingChatModel::toolCall)
                            .toList());
        if (message instanceof ToolResponseMessage tool)
            value.put(
                    "tool_responses",
                    tool.getResponses().stream()
                            .map(t -> Map.of("tool_call_id", t.id(), "name", t.name(), "content", t.responseData()))
                            .toList());
        return value;
    }

    private Map<String, Object> output(ChatResponse response) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put(
                "messages",
                response == null
                        ? List.of()
                        : response.getResults().stream()
                                .map(g -> message(g.getOutput()))
                                .toList());
        Map<String, Object> usage = usage(response);
        if (usage != null) value.put("usage_metadata", usage);
        return value;
    }

    private Map<String, Object> usage(ChatResponse response) {
        if (response == null
                || response.getMetadata() == null
                || response.getMetadata().getUsage() == null) return null;
        var u = response.getMetadata().getUsage();
        if (u.getTotalTokens() == null || u.getTotalTokens() <= 0) return null;
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("input_tokens", u.getPromptTokens());
        value.put("output_tokens", u.getCompletionTokens());
        value.put("total_tokens", u.getTotalTokens());
        if (pricing != null
                && pricing.getPricing().containsKey(model)
                && u.getPromptTokens() != null
                && u.getCompletionTokens() != null) {
            var rates = pricing.getPricing().get(model);
            java.math.BigDecimal input = java.math.BigDecimal.valueOf(u.getPromptTokens())
                    .multiply(java.math.BigDecimal.valueOf(rates.getInputPer1k()))
                    .movePointLeft(3);
            java.math.BigDecimal output = java.math.BigDecimal.valueOf(u.getCompletionTokens())
                    .multiply(java.math.BigDecimal.valueOf(rates.getOutputPer1k()))
                    .movePointLeft(3);
            value.put("input_cost", input);
            value.put("output_cost", output);
            value.put("total_cost", input.add(output));
        }
        return value;
    }
}
