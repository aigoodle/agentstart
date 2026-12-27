package io.aigoodle.runtime.agentscope;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.*;
import io.aigoodle.agent.api.AgentUsage;
import io.aigoodle.common.context.ModelExecutionScope;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.options.ModelOptions;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.observability.api.LlmCallMeasurement;
import io.aigoodle.observability.api.LlmMeasurementSink;
import io.aigoodle.observability.api.TokenUsage;
import io.aigoodle.telemetry.api.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import reactor.core.publisher.Flux;

/** Captures attribution before crossing Reactor threads and meters each native provider attempt. */
final class TrackedAgentScopeModel implements Model {
    private final Model delegate;
    private final String provider;
    private final io.aigoodle.ai.chat.ChatOptions endpointDefaults;
    private final io.aigoodle.ai.chat.ChatOptions agentDefaults;
    private final AgentScopeCallBudget budget;
    private final Consumer<AgentUsage> usageRecorder;
    private final LlmMeasurementSink metrics;
    private final ObservationTracer tracer;
    private final ModelExecutionScope.Attribution attribution;
    private final TraceContext parent;
    private final String workflowRunId;
    private final io.aigoodle.common.context.CurrentUser caller;
    private final Msg fileContext;

    TrackedAgentScopeModel(
            Model delegate,
            ModelEndpoint endpoint,
            Map<String, Object> modelSettings,
            AgentScopeCallBudget budget,
            Consumer<AgentUsage> usageRecorder,
            LlmMeasurementSink metrics,
            ObservationTracer tracer,
            ModelExecutionScope.Attribution attribution) {
        this(delegate, endpoint, modelSettings, budget, usageRecorder, metrics, tracer, attribution, null);
    }

    TrackedAgentScopeModel(
            Model delegate,
            ModelEndpoint endpoint,
            Map<String, Object> modelSettings,
            AgentScopeCallBudget budget,
            Consumer<AgentUsage> usageRecorder,
            LlmMeasurementSink metrics,
            ObservationTracer tracer,
            ModelExecutionScope.Attribution attribution,
            Msg fileContext) {
        this.fileContext = fileContext;
        this.delegate = delegate;
        this.provider = endpoint.getProviderName();
        this.endpointDefaults = ModelOptions.samplingOptions(endpoint.getProperties());
        this.agentDefaults = ModelOptions.samplingOptions(modelSettings);
        this.budget = budget;
        this.usageRecorder = usageRecorder;
        this.metrics = metrics;
        this.tracer = tracer;
        this.attribution = attribution;
        this.parent = ObservationContext.current();
        var workflow = ModelExecutionScope.current();
        this.workflowRunId = workflow != null && workflow.nodeId() != null ? workflow.runId() : null;
        this.caller = UserContextHolder.get();
    }

    public String getModelName() {
        return delegate.getModelName();
    }

    public int getContextWindowSize() {
        return delegate.getContextWindowSize();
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

    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        // SDK tool schemas, headers and provider-specific extras are deliberately never inspected here.
        var sampling = options == null
                ? null
                : io.aigoodle.ai.chat.ChatOptions.builder()
                        .temperature(options.getTemperature())
                        .topP(options.getTopP())
                        .topK(options.getTopK())
                        .maxTokens(options.getMaxTokens())
                        .maxCompletionTokens(options.getMaxCompletionTokens())
                        .frequencyPenalty(options.getFrequencyPenalty())
                        .presencePenalty(options.getPresencePenalty())
                        .seed(options.getSeed())
                        .build();
        var parameters = ModelOptions.samplingParameters(endpointDefaults, agentDefaults, sampling);
        return Flux.defer(() -> {
            // Only the actual model request sees file material. Neither SDK state nor telemetry owns this copy.
            var input = withFileContext(messages);
            // The observer is attached inside the SDK retry boundary, so failed attempts are counted too.
            if (delegate.observesProviderAttempts()) {
                ModelRequestObserver observer = (request, model, vendor) -> measure(request, messages, parameters);
                return delegate.stream(input, tools, options)
                        .contextWrite(context -> context.put(ModelRequestObserver.class, observer));
            }
            return measure(Flux.defer(() -> delegate.stream(input, tools, options)), messages, parameters);
        });
    }

    private List<Msg> withFileContext(List<Msg> messages) {
        if (fileContext == null) return messages;
        var input = new java.util.ArrayList<>(messages);
        int index = input.size() - 1;
        while (index >= 0 && input.get(index).getRole() != io.agentscope.core.message.MsgRole.USER) index--;
        if (index >= 0) input.add(index, fileContext);
        return input;
    }

    private Flux<ChatResponse> measure(Flux<ChatResponse> source, List<Msg> messages, Map<String, Object> parameters) {
        return Flux.defer(() -> {
            budget.modelCall();
            long start = System.nanoTime();
            var latest = new AtomicReference<ChatUsage>();
            var recorded = new AtomicBoolean();
            var outputs = java.util.Collections.synchronizedList(new java.util.ArrayList<Object>());
            var inputs = JsonUtils.mapper().convertValue(messages, java.util.List.class);
            ObservationRun observation;
            try (var scope = ObservationContext.open(parent)) {
                observation = tracer.start(
                        getModelName(),
                        RunType.llm,
                        Map.of("messages", inputs),
                        Map.of(
                                "tenant_id",
                                attribution.tenantId(),
                                "agent_run_id",
                                attribution.runId(),
                                "provider",
                                provider == null ? "unknown" : provider));
            }
            if (!parameters.isEmpty()) observation.parameters(parameters);
            var firstToken = new AtomicBoolean();
            var related = new java.util.LinkedHashMap<String, Object>();
            if (workflowRunId != null) related.put("workflow_execution_id", workflowRunId);
            if (attribution.nodeId() != null) related.put("node_id", attribution.nodeId());
            if (attribution.appId() != null) related.put("app_id", attribution.appId());
            if (attribution.conversationId() != null) related.put("conversation_id", attribution.conversationId());
            observation.metadata(related);
            Consumer<Throwable> record = error -> {
                if (!recorded.compareAndSet(false, true)) return;
                var usage = latest.get();
                var value = usage == null
                        ? new AgentUsage(0, 0, 0, 0, 0, 0, 1)
                        : new AgentUsage(
                                usage.getInputTokens(),
                                usage.getOutputTokens(),
                                usage.getCachedTokens(),
                                usage.getCacheCreationTokens(),
                                usage.getReasoningTokens(),
                                usage.getToolUsePromptTokens(),
                                1);
                budget.recordTokens(value.totalTokens());
                if (usageRecorder != null) usageRecorder.accept(value);
                try (var scope = ObservationContext.open(observation.context())) {
                    java.util.List<Object> outputSnapshot;
                    synchronized (outputs) {
                        outputSnapshot = java.util.List.copyOf(outputs);
                    }
                    observation.outputs(Map.of("content", outputSnapshot));
                    if (usage != null) {
                        observation.metadata(Map.of(
                                "usage", JsonUtils.mapper().convertValue(value, java.util.Map.class),
                                "total_tokens", value.totalTokens()));
                    }
                    if (metrics != null)
                        UserContextHolder.runAs(
                                caller,
                                () -> metrics.record(new LlmCallMeasurement(
                                                provider,
                                                getModelName(),
                                                attribution.tenantId(),
                                                TokenUsage.of(
                                                        (int) value.inputTokens(), (int) value.outputTokens(), null),
                                                (System.nanoTime() - start) / 1_000_000,
                                                error == null,
                                                error == null
                                                        ? null
                                                        : error.getClass().getSimpleName(),
                                                attribution.appId())
                                        .withPayload(
                                                JsonUtils.toJson(inputs),
                                                JsonUtils.toJson(outputSnapshot),
                                                attribution.conversationId(),
                                                attribution.runId(),
                                                attribution.nodeId())));
                    if (error instanceof java.util.concurrent.CancellationException)
                        observation.cancel(error.getMessage());
                    else if (error != null) observation.failure(error);
                    else observation.success();
                }
            };
            return source.map(TrackedAgentScopeModel::withToolArguments)
                    .contextWrite(context -> {
                        var propagated = context.put(ModelExecutionScope.CONTEXT_KEY, attribution);
                        if (observation.context() != null)
                            propagated = propagated.put(ObservationContext.CONTEXT_KEY, observation.context());
                        if (caller != null) propagated = propagated.put(UserContextHolder.CONTEXT_KEY, caller);
                        return propagated;
                    })
                    .doOnNext(response -> {
                        if (response.getFinishReason() != null)
                            observation.metadata(Map.of(
                                    "finish_reason", response.getFinishReason().toString()));
                        if (response.getContent() != null
                                && response.getContent().stream()
                                        .anyMatch(block -> block instanceof io.agentscope.core.message.TextBlock text
                                                && text.getText() != null
                                                && !text.getText().isEmpty())
                                && firstToken.compareAndSet(false, true)) {
                            observation.event("new_token", Map.of());
                            observation.metadata(Map.of("first_token_ms", (System.nanoTime() - start) / 1_000_000));
                        }
                        if (response.getUsage() != null) latest.set(response.getUsage());
                        if (response.getContent() != null
                                && !response.getContent().isEmpty())
                            outputs.addAll(
                                    JsonUtils.mapper().convertValue(response.getContent(), java.util.List.class));
                    })
                    .doOnComplete(() -> record.accept(null))
                    .doOnError(record)
                    .doOnCancel(() -> record.accept(new java.util.concurrent.CancellationException("Model cancelled")));
        });
    }

    private static ChatResponse withToolArguments(ChatResponse response) {
        if (response.getContent() == null
                || response.getContent().stream()
                        .noneMatch(block -> block instanceof io.agentscope.core.message.ToolUseBlock tool
                                && tool.getContent() == null)) return response;
        var content = response.getContent().stream()
                .map(block -> {
                    if (block instanceof io.agentscope.core.message.ToolUseBlock tool && tool.getContent() == null) {
                        return (io.agentscope.core.message.ContentBlock) new io.agentscope.core.message.ToolUseBlock(
                                tool.getId(),
                                tool.getName(),
                                tool.getInput(),
                                JsonUtils.toJson(tool.getInput()),
                                tool.getMetadata(),
                                tool.getState());
                    }
                    return block;
                })
                .toList();
        return new ChatResponse(
                response.getId(), content, response.getUsage(), response.getMetadata(), response.getFinishReason());
    }
}
