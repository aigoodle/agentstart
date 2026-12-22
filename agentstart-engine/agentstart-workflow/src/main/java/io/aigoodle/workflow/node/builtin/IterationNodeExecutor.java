package io.aigoodle.workflow.node.builtin;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.engine.WorkflowRunOptions;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Runs a sub-workflow once per element of a list variable. Config:
 * <ul>
 *   <li>{@code inputList} — dotted pool path resolving to a {@code List}</li>
 *   <li>{@code subGraph} — an inline {@link WorkflowGraph} definition (as a Map)</li>
 *   <li>{@code itemKey} / {@code indexKey} — names used to expose the current item /
 *       zero-based index to the sub-graph via its {@code sys} namespace
 *       (defaults: {@code item} / {@code index})</li>
 *   <li>{@code outputKey} — where to store the aggregated list of sub-run outputs
 *       (default {@code output})</li>
 * </ul>
 * A failed sub-run fails the iteration node; use {@code continueOnError=true} to
 * keep going and collect nulls in the aggregated output.
 * <p>
 * WorkflowEngine is injected lazily to break the DI cycle (executors are collected
 * into the registry the engine uses).
 */
public class IterationNodeExecutor implements NodeExecutor {

    private final Supplier<WorkflowEngine> engineSupplier;

    public IterationNodeExecutor(Supplier<WorkflowEngine> engineSupplier) {
        this.engineSupplier = engineSupplier;
    }

    @Override
    public NodeType type() {
        return NodeType.ITERATION;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        Object inputValue = resolveInputValue(node, context);
        if (!(inputValue instanceof List<?> items)) {
            return NodeResult.failure("Iteration 'inputList' must resolve to a list");
        }

        WorkflowGraph subGraph = parseSubGraph(node.get("subGraph"));
        if (subGraph == null || subGraph.getNodes().isEmpty()) {
            return NodeResult.failure("Iteration requires a non-empty 'subGraph'");
        }

        IterationConfiguration configuration = IterationConfiguration.from(node);
        WorkflowEngine workflowEngine = engineSupplier.get();
        List<Object> collectedOutputs = new ArrayList<>(items.size());
        int startIndex = 0;
        Object durableCursor = context.iterationCursor(node.getId());
        if (durableCursor instanceof Map<?, ?> cursor) {
            Object nextIndex = cursor.get("nextIndex");
            if (nextIndex instanceof Number number) startIndex = Math.max(0, number.intValue());
            Object priorOutputs = cursor.get("outputs");
            if (priorOutputs instanceof List<?> list) collectedOutputs.addAll(list);
        }
        for (int index = startIndex; index < items.size(); index++) {
            context.throwIfCancelled();
            Map<String, Object> iterationInputs = configuration.inputsFor(items.get(index), index);
            var child = new io.aigoodle.workflow.engine.IterationCheckpoint(context, node.getId(), Map.of());
            WorkflowRunResult iterationResult = workflowEngine.run(
                    subGraph,
                    iterationInputs,
                    context.getConversationId(),
                    null,
                    context.getChatSink() == null ? null : context.getChatSink().nodeEventsOnly(),
                    context.getTenantId(),
                    new WorkflowRunOptions(
                                    Duration.ofMinutes(5), Duration.ofMinutes(1), 64, context.getCancellationToken())
                            .withRunId(child.runId())
                            .withResourceTenantId(context.resourceTenant())
                            .withAppId(context.getAppId())
                            .withTelemetryMetadata(Map.of("iteration_node_id", node.getId(), "iteration_index", index)),
                    child.state(),
                    child);
            if (iterationResult.getStatus() == io.aigoodle.workflow.engine.WorkflowRunStatus.WAITING) {
                return child.suspend(context, node.getId(), iterationResult, index, "outputs", collectedOutputs);
            }
            if (iterationResult.isSuccess()) {
                collectedOutputs.add(collectOutput(node, iterationResult));
                context.checkpointIteration(
                        node.getId(), Map.of("nextIndex", index + 1, "outputs", new ArrayList<>(collectedOutputs)));
                continue;
            }
            if (configuration.continueOnError()) {
                collectedOutputs.add(null);
                context.checkpointIteration(
                        node.getId(), Map.of("nextIndex", index + 1, "outputs", new ArrayList<>(collectedOutputs)));
                continue;
            }
            return NodeResult.failure("Iteration failed at index " + index + ": " + iterationResult.getError());
        }
        return NodeResult.of(configuration.outputVariable(), collectedOutputs);
    }

    private static Object collectOutput(NodeDef node, WorkflowRunResult result) {
        String field = node.getString("outputField");
        if (field == null || field.isBlank()) return result.getOutputs();
        Map<String, Object> outputs = result.getOutputs();
        if (outputs == null || !outputs.containsKey(field)) {
            throw new IllegalArgumentException(
                    "Iteration output field '" + field + "' is missing from sub-workflow END outputs");
        }
        return outputs.get(field);
    }

    private static Object resolveInputValue(NodeDef node, ExecutionContext context) {
        String inputReference = node.getString("inputList");
        if (inputReference == null || inputReference.isBlank()) {
            Object selector = node.get("iteratorVariableSelector");
            if (selector instanceof List<?> parts && !parts.isEmpty()) {
                inputReference = parts.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining("."));
            }
        }
        return inputReference == null ? null : context.getPool().get(inputReference);
    }

    private static WorkflowGraph parseSubGraph(Object configuredGraph) {
        if (configuredGraph == null) {
            return null;
        }
        if (configuredGraph instanceof WorkflowGraph graph) {
            return graph;
        }
        // Config maps come from JSON, so round-trip through JsonUtils to bind the shape.
        String graphJson = configuredGraph instanceof String json ? json : JsonUtils.toJson(configuredGraph);
        return JsonUtils.parse(graphJson, WorkflowGraph.class);
    }
}
