package io.aigoodle.runtime.agentscope;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.common.util.JsonUtils;
import java.util.*;
import java.util.function.Consumer;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Plans through the same tracked native model; the SDK owns subsequent execution and approval. */
final class PlanningAgentScopeModel implements Model {
    private static final String PREFIX = "Execution plan: ";
    private final Model delegate;
    private final RuntimeContext context;
    private final int maximumSteps;
    private String plan;

    PlanningAgentScopeModel(Model delegate, RuntimeContext context, int maximumSteps) {
        this.delegate = delegate;
        this.context = context;
        this.maximumSteps = maximumSteps;
        List<AgentStep> previous = context.get("previousSteps");
        if (previous != null)
            previous.stream()
                    .filter(step -> step.getKind() == AgentStep.Kind.THOUGHT)
                    .map(AgentStep::getContent)
                    .filter(Objects::nonNull)
                    .filter(text -> text.startsWith(PREFIX))
                    .reduce((first, last) -> last)
                    .ifPresent(text -> plan = text.substring(PREFIX.length()));
    }

    public String getModelName() {
        return delegate.getModelName();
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

    public int getContextWindowSize() {
        return delegate.getContextWindowSize();
    }

    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return Flux.defer(() -> {
            Mono<String> prepared = plan == null ? createPlan(messages, options) : Mono.just(plan);
            return prepared.flatMapMany(value -> {
                var input = new ArrayList<>(messages);
                input.add(
                        message(
                                MsgRole.USER,
                                PREFIX + value
                                        + "\nExecute this plan for the original task. Use actual tool results and provide the final answer."));
                return delegate.stream(input, tools, options);
            });
        });
    }

    private Mono<String> createPlan(List<Msg> messages, GenerateOptions options) {
        var input = new ArrayList<>(messages);
        input.add(message(
                MsgRole.USER,
                "Before executing the task, produce a JSON array of 1 to " + maximumSteps
                        + " short step strings. Output ONLY the JSON array. Do not execute tools yet."));
        return delegate.stream(input, List.of(), options)
                .map(PlanningAgentScopeModel::text)
                .collectList()
                .map(parts -> {
                    String value = String.join("", parts).strip();
                    try {
                        var steps = JsonUtils.mapper().readTree(value);
                        if (!steps.isArray() || steps.isEmpty() || steps.size() > maximumSteps)
                            throw new IllegalArgumentException("Invalid execution plan size");
                        for (var step : steps)
                            if (!step.isTextual() || step.asText().isBlank())
                                throw new IllegalArgumentException("Execution plan steps must be nonempty strings");
                        plan = steps.toString();
                    } catch (java.io.IOException failure) {
                        throw new IllegalArgumentException("AgentScope planner must return a JSON array", failure);
                    }
                    Consumer<AgentStep> recorder = context.get("stepRecorder");
                    if (recorder != null) recorder.accept(AgentStep.of(AgentStep.Kind.THOUGHT, PREFIX + plan));
                    return plan;
                });
    }

    private static Msg message(MsgRole role, String value) {
        return Msg.builder().role(role).textContent(value).build();
    }

    private static String text(ChatResponse response) {
        return response.getContent() == null
                ? ""
                : response.getContent().stream()
                        .filter(TextBlock.class::isInstance)
                        .map(TextBlock.class::cast)
                        .map(TextBlock::getText)
                        .collect(java.util.stream.Collectors.joining());
    }
}
