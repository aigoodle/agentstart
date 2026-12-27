package io.aigoodle.workflow.engine;

import io.aigoodle.agent.api.AgentUsage;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.node.WorkflowWaitRequest;
import java.util.List;
import java.util.Map;
import lombok.Data;

/**
 * The outcome of a whole workflow run: the END node's outputs, every executed step
 * (for observability) and overall success/error.
 */
@Data
public class WorkflowRunResult {
    private String traceId;

    private String runId;
    private boolean success;
    private WorkflowRunStatus status;
    private String error;
    private Map<String, Object> outputs;
    private List<StepRecord> steps;
    private String waitingNodeId;
    private WorkflowWaitRequest waitRequest;

    public static WorkflowRunResult forRun(String runId, List<StepRecord> steps) {
        WorkflowRunResult result = new WorkflowRunResult();
        result.runId = runId;
        result.steps = steps;
        result.status = WorkflowRunStatus.RUNNING;
        return result;
    }

    public WorkflowRunResult succeed(Map<String, Object> outputs) {
        this.success = true;
        this.status = WorkflowRunStatus.SUCCEEDED;
        this.error = null;
        this.outputs = outputs;
        return this;
    }

    public WorkflowRunResult terminate(WorkflowRunStatus status, String error, Map<String, Object> outputs) {
        this.success = false;
        this.status = status;
        this.error = error;
        this.outputs = outputs;
        return this;
    }

    public WorkflowRunResult waiting(String nodeId, WorkflowWaitRequest request, Map<String, Object> outputs) {
        this.success = false;
        this.status = WorkflowRunStatus.WAITING;
        this.waitingNodeId = nodeId;
        this.waitRequest = request;
        this.outputs = outputs;
        return this;
    }

    public WorkflowRunResult fail(String error, Map<String, Object> outputs) {
        this.success = false;
        this.status = WorkflowRunStatus.FAILED;
        this.error = error;
        this.outputs = outputs;
        return this;
    }

    /** Convenience accessor for a single named output. */
    public Object output(String key) {
        return outputs == null ? null : outputs.get(key);
    }

    /** Only report measured usage. Older snapshots have a total but no input/output split. */
    public AgentUsage chatUsage() {
        if (steps == null) return null;
        AgentUsage total = null;
        for (var step : steps) {
            AgentUsage measured = step.getChatUsage();
            if (measured != null && measured.totalTokens() > 0)
                total = total == null ? measured : total.plus(measured);
        }
        return total;
    }

    /** User-visible answer nodes in execution order, with END output fallback. */
    public String answer() {
        String answers = steps == null
                ? ""
                : steps.stream()
                        .filter(step ->
                                !step.isFailed() && step.getNodeType() == io.aigoodle.workflow.graph.NodeType.ANSWER)
                        .map(step -> step.getOutputs() == null
                                ? null
                                : step.getOutputs().get("answer"))
                        .filter(java.util.Objects::nonNull)
                        .map(Object::toString)
                        .collect(java.util.stream.Collectors.joining());
        if (!answers.isEmpty()) return answers;
        if (outputs == null || outputs.isEmpty()) return "";
        for (String key : java.util.List.of("answer", "text", "output", "result")) {
            Object value = outputs.get(key);
            if (value != null) return answerValue(value);
        }
        if (outputs.size() == 1) {
            Object value = outputs.values().iterator().next();
            return value == null ? "" : answerValue(value);
        }
        return io.aigoodle.common.util.JsonUtils.toJson(outputs);
    }

    /** Select only opted-in replies for memory, without changing client output or run logs. */
    public String answerForMemory(String displayedAnswer) {
        if (steps == null
                || steps.stream()
                        .noneMatch(step -> step.getNodeType() == io.aigoodle.workflow.graph.NodeType.ANSWER
                                && Boolean.FALSE.equals(step.getRecordToMemory()))) return displayedAnswer;
        // Do not fall back to END outputs when every ANSWER opted out: they often
        // contain the same reply and would silently bypass the node setting.
        return steps.stream()
                .filter(step -> !step.isFailed()
                        && step.getNodeType() == io.aigoodle.workflow.graph.NodeType.ANSWER
                        && !Boolean.FALSE.equals(step.getRecordToMemory()))
                .map(step ->
                        step.getOutputs() == null ? null : step.getOutputs().get("answer"))
                .filter(java.util.Objects::nonNull)
                .map(Object::toString)
                .collect(java.util.stream.Collectors.joining());
    }

    public String text() {
        Object textOutput = output("text");
        if (textOutput == null && outputs != null && outputs.size() == 1) {
            textOutput = outputs.values().iterator().next();
        }
        return textOutput == null ? null : String.valueOf(textOutput);
    }

    private static String answerValue(Object value) {
        var compact = io.aigoodle.common.util.ArtifactMessages.compact(value);
        if (compact != null) return io.aigoodle.common.util.JsonUtils.toJson(compact);
        return value instanceof Map<?, ?> || value instanceof java.util.List<?>
                ? io.aigoodle.common.util.JsonUtils.toJson(value)
                : value.toString();
    }
}
