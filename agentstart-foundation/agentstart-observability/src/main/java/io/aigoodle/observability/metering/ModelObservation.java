package io.aigoodle.observability.metering;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.ai.embedding.*;
import io.aigoodle.common.context.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.options.ModelOptions;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.observability.api.*;
import io.aigoodle.observability.service.LlmMetricsService;
import io.aigoodle.telemetry.api.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import reactor.core.publisher.*;

/** Native-only instrumentation. Capture execution identity before crossing asynchronous boundaries. */
public final class ModelObservation {
    private ModelObservation() {}

    public static ChatModel chat(
            ChatModel delegate, ModelEndpoint endpoint, LlmMetricsService metrics, ObservationTracer tracer) {
        var defaults = ModelOptions.samplingOptions(endpoint.getProperties());
        return new ChatModel() {
            public String getModelName() {
                return delegate.getModelName();
            }

            public int getContextWindowSize() {
                return delegate.getContextWindowSize();
            }

            public boolean observesProviderAttempts() {
                return delegate.observesProviderAttempts();
            }

            public boolean supportsNativeStructuredOutput() {
                return delegate.supportsNativeStructuredOutput();
            }

            public boolean supportsNativeStructuredOutputWithTools() {
                return delegate.supportsNativeStructuredOutputWithTools();
            }

            public boolean supportsToolChoiceSpecific() {
                return delegate.supportsToolChoiceSpecific();
            }

            public Flux<ChatResponse> stream(List<ChatMessage> messages, List<ToolSchema> tools, ChatOptions options) {
                var scope = ModelExecutionScope.current();
                var principal = UserContextHolder.get();
                var parent = ObservationContext.current();
                var parameters = ModelOptions.samplingParameters(defaults, options);
                // Only the provider receives request-scoped file contents. Both trace and metric inputs
                // are serialized by Measurement, including for retries observed by the provider.
                var observed = messages.stream()
                        .filter(message -> !Boolean.TRUE.equals(message.getMetadata().get("transientFileContext")))
                        .toList();
                return Flux.defer(() -> {
                    java.util.function.Function<Flux<ChatResponse>, Flux<ChatResponse>> measure =
                            source -> Flux.defer(() -> {
                                var call = new Measurement(
                                        endpoint,
                                        metrics,
                                        tracer,
                                        scope,
                                        principal,
                                        parent,
                                        Map.of("messages", observed),
                                        RunType.llm);
                                if (!parameters.isEmpty()) call.observation.parameters(parameters);
                                return source.contextWrite(context -> {
                                            var propagated = context;
                                            if (scope != null)
                                                propagated = propagated.put(ModelExecutionScope.CONTEXT_KEY, scope);
                                            if (principal != null)
                                                propagated = propagated.put(UserContextHolder.CONTEXT_KEY, principal);
                                            if (call.observation.context() != null)
                                                propagated = propagated.put(
                                                        ObservationContext.CONTEXT_KEY, call.observation.context());
                                            return propagated;
                                        })
                                        .doOnNext(chunk -> {
                                            if (chunk.getFinishReason() != null
                                                    && !chunk.getFinishReason().isBlank())
                                                call.observation.metadata(
                                                        Map.of("finish_reason", chunk.getFinishReason()));
                                            if (chunk.getUsage() != null) {
                                                var usage = chunk.getUsage();
                                                call.usage.set(TokenUsage.of(
                                                        usage.getInputTokens(),
                                                        usage.getOutputTokens(),
                                                        usage.getTotalTokens()));
                                                call.observation.metadata(Map.of(
                                                        "usage",
                                                        Map.of(
                                                                "input_tokens",
                                                                usage.getInputTokens(),
                                                                "output_tokens",
                                                                usage.getOutputTokens(),
                                                                "cached_tokens",
                                                                usage.getCachedTokens(),
                                                                "cache_creation_tokens",
                                                                usage.getCacheCreationTokens(),
                                                                "reasoning_tokens",
                                                                usage.getReasoningTokens())));
                                            }
                                            if (chunk.getContent() != null) {
                                                call.outputs.addAll(chunk.getContent());
                                                if (chunk.getContent().stream()
                                                                .anyMatch(block -> block instanceof TextBlock text
                                                                        && text.getText() != null
                                                                        && !text.getText()
                                                                                .isEmpty())
                                                        && call.firstToken.compareAndSet(false, true)) {
                                                    call.observation.event("new_token", Map.of());
                                                    call.observation.metadata(Map.of(
                                                            "first_token_ms",
                                                            (System.nanoTime() - call.start) / 1_000_000));
                                                }
                                            }
                                        })
                                        .doOnComplete(() -> call.end(null))
                                        .doOnError(call::end)
                                        .doOnCancel(() -> call.end(new java.util.concurrent.CancellationException(
                                                "ChatModel subscription cancelled")));
                            });
                    if (delegate.observesProviderAttempts()) {
                        ModelAttemptObserver observer = (request, model, vendor) -> measure.apply(request);
                        return delegate.stream(messages, tools, options)
                                .contextWrite(context -> context.put(ModelAttemptObserver.class, observer));
                    }
                    return measure.apply(Flux.defer(() -> delegate.stream(messages, tools, options)));
                });
            }
        };
    }

    public static EmbeddingModel embedding(
            EmbeddingModel delegate, ModelEndpoint endpoint, LlmMetricsService metrics, ObservationTracer tracer) {
        return new EmbeddingModel() {
            public String getModelName() {
                return delegate.getModelName();
            }

            public int getDimensions() {
                return delegate.getDimensions();
            }

            public Mono<EmbeddingResponse> embed(ContentBlock block) {
                var scope = ModelExecutionScope.current();
                var principal = UserContextHolder.get();
                var parent = ObservationContext.current();
                return Mono.defer(() -> {
                    var call = new Measurement(
                            endpoint,
                            metrics,
                            tracer,
                            scope,
                            principal,
                            parent,
                            block instanceof TextBlock text
                                    ? Map.of("texts", List.of(text.getText()))
                                    : Map.of("content", block),
                            RunType.embedding);
                    return Mono.defer(() -> delegate.embed(block))
                            .contextWrite(context -> {
                                var propagated = context;
                                if (scope != null) propagated = propagated.put(ModelExecutionScope.CONTEXT_KEY, scope);
                                if (principal != null)
                                    propagated = propagated.put(UserContextHolder.CONTEXT_KEY, principal);
                                if (call.observation.context() != null)
                                    propagated =
                                            propagated.put(ObservationContext.CONTEXT_KEY, call.observation.context());
                                return propagated;
                            })
                            .doOnNext(response -> {
                                if (response.getUsage() != null) {
                                    int inputTokens = response.getUsage().getInputTokens();
                                    call.usage.set(TokenUsage.of(inputTokens, 0, inputTokens));
                                    call.observation.metadata(Map.of("usage", Map.of("input_tokens", inputTokens)));
                                }
                                call.outputs.add(Map.of("dimensions", response.getEmbedding().length));
                            })
                            .doOnSuccess(ignored -> call.end(null))
                            .doOnError(call::end)
                            .doOnCancel(() -> call.end(new java.util.concurrent.CancellationException(
                                    "Embedding subscription cancelled")));
                });
            }
        };
    }

    public static io.aigoodle.model.image.ImageModel image(
            io.aigoodle.model.image.ImageModel delegate,
            ModelEndpoint endpoint,
            LlmMetricsService metrics,
            ObservationTracer tracer) {
        return (prompt, images, parameters) -> {
            var input = new LinkedHashMap<String, Object>();
            input.put("prompt", prompt);
            input.put("referenceImages", images);
            input.put("parameters", parameters);
            var call = new Measurement(
                    endpoint,
                    metrics,
                    tracer,
                    ModelExecutionScope.current(),
                    UserContextHolder.get(),
                    ObservationContext.current(),
                    input,
                    RunType.llm);
            try (var scope = ObservationContext.open(call.observation.context())) {
                call.observation.metadata(Map.of("model_type", "IMAGE"));
                try {
                    var result = delegate.generate(prompt, images, parameters);
                    call.outputs.add(result);
                    call.end(null);
                    return result;
                } catch (RuntimeException failure) {
                    call.end(failure);
                    throw failure;
                }
            }
        };
    }

    private static final class Measurement {
        final long start = System.nanoTime();
        final AtomicBoolean ended = new AtomicBoolean();
        final AtomicBoolean firstToken = new AtomicBoolean();
        final AtomicReference<TokenUsage> usage = new AtomicReference<>();
        final List<Object> outputs = Collections.synchronizedList(new ArrayList<>());
        final ModelExecutionScope.Attribution scope;
        final ModelCallContext context;
        final String input;
        final RunType kind;
        final LlmMetricsService metrics;
        final ObservationRun observation;

        Measurement(
                ModelEndpoint endpoint,
                LlmMetricsService metrics,
                ObservationTracer tracer,
                ModelExecutionScope.Attribution scope,
                CurrentUser user,
                TraceContext parent,
                Map<String, Object> input,
                RunType kind) {
            this.kind = kind;
            this.scope = scope;
            this.metrics = metrics;
            this.input = JsonUtils.toJson(input);
            String tenant =
                    scope == null ? (user == null ? endpoint.getTenantId() : user.getTenantId()) : scope.tenantId();
            String app = scope == null ? (user == null ? null : user.getAppId()) : scope.appId();
            context = new ModelCallContext(endpoint.getProviderName(), endpoint.getModelName(), tenant, app);
            var metadata = new LinkedHashMap<String, Object>();
            metadata.put("tenant_id", tenant);
            metadata.put("provider", endpoint.getProviderName());
            if (scope != null) {
                metadata.put("workflow_run_id", scope.runId());
                metadata.put("node_id", scope.nodeId());
            }
            try (var restored = ObservationContext.open(parent)) {
                Map<String, Object> traceInput = JsonUtils.mapper()
                        .convertValue(
                                input, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
                observation = tracer.start(endpoint.getModelName(), kind, traceInput, metadata);
            }
        }

        void end(Throwable error) {
            if (!ended.compareAndSet(false, true)) return;
            List<Object> result;
            synchronized (outputs) {
                result = List.copyOf(outputs);
            }
            var tokens = usage.get();
            long ms = (System.nanoTime() - start) / 1_000_000;
            try (var restored = ObservationContext.open(observation.context())) {
                observation.outputs(
                        kind == RunType.embedding
                                        && !result.isEmpty()
                                        && result.getLast() instanceof Map<?, ?> dimensions
                                ? java.util.Collections.singletonMap("dimensions", dimensions.get("dimensions"))
                                : Map.of("content", JsonUtils.mapper().convertValue(result, java.util.List.class)));
                if (tokens != null) {
                    observation.metadata(Map.of("total_tokens", tokens.totalTokens()));
                    if (metrics != null)
                        observation.metadata(Map.of("cost_micros", metrics.costMicros(context.model(), tokens)));
                }
                if (error == null) observation.success();
                else if (error instanceof java.util.concurrent.CancellationException)
                    observation.cancel(error.getMessage());
                else observation.failure(error);
                if (metrics != null)
                    metrics.record(new LlmCallMeasurement(
                                    context.provider(),
                                    context.model(),
                                    context.tenantId(),
                                    tokens,
                                    ms,
                                    error == null,
                                    error == null ? null : error.getClass().getSimpleName(),
                                    context.appId())
                            .withPayload(
                                    input,
                                    JsonUtils.toJson(result),
                                    scope == null ? null : scope.conversationId(),
                                    scope == null ? null : scope.runId(),
                                    scope == null ? null : scope.nodeId()));
            }
        }
    }
}
