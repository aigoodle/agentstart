package io.aigoodle.workflow.engine;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeResult;
import java.util.*;

/** Saves the suspended item alongside the cursor, including completed siblings and nested cursors. */
public final class IterationCheckpoint implements WorkflowExecutionObserver {
    private final Map<String, WorkflowResumeState.ResumedNode> terminal = new LinkedHashMap<>();
    private final Map<String, Integer> attempts = new LinkedHashMap<>();
    private final WorkflowResumeState state;
    private ExecutionContext child;
    private final String runId;
    private final ExecutionContext parent;
    private final String owner;

    public IterationCheckpoint(ExecutionContext parent, String nodeId, Map<String, Map<String, Object>> inherited) {
        this.parent = parent;
        this.owner = nodeId;
        var cursor = parent.iterationCursor(nodeId);
        if (cursor instanceof Map<?, ?> saved && saved.get("childState") != null) {
            var restored = JsonUtils.convert(saved.get("childState"), WorkflowResumeState.class);
            runId = saved.get("childRunId").toString();
            var pool = new LinkedHashMap<>(restored.variablePool());
            String waiting = saved.get("waitingNode").toString();
            Object resume = parent.getPool().namespace(nodeId).get("_resume");
            if (resume != null) {
                var values = new LinkedHashMap<>(pool.getOrDefault(waiting, Map.of()));
                values.put("_resume", resume);
                pool.put(waiting, values);
                parent.getPool().namespace(nodeId).remove("_resume");
            }
            terminal.putAll(restored.terminalNodes());
            attempts.putAll(restored.attempts());
            state = new WorkflowResumeState(terminal, pool, attempts, restored.iterationCursors());
        } else {
            runId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
            state = new WorkflowResumeState(Map.of(), inherited, Map.of(), Map.of());
        }
    }

    public WorkflowResumeState state() {
        return state;
    }

    public String runId() {
        return runId;
    }

    @Override
    public synchronized void agentBound(String nodeId, Map<String, String> binding, ExecutionContext context) {
        var entries = new LinkedHashMap<String, String>();
        binding.forEach((key, value) -> entries.put(runId + "/" + nodeId + "/" + key, value));
        var active = new LinkedHashMap<String, String>();
        if (parent.getPool().namespace(owner).get("_activeChildBindings") instanceof Map<?, ?> previous)
            previous.forEach((key, value) -> active.put(key.toString(), value.toString()));
        active.putAll(entries);
        parent.getPool().put(owner, "_activeChildBindings", active);
        parent.getBindingListener().accept(owner, entries);
    }

    @Override
    public synchronized void nodeFinished(
            NodeDef node, NodeExecutionStatus status, NodeResult result, int attempt, ExecutionContext context) {
        child = context;
        attempts.put(node.getId(), attempt);
        if (status == NodeExecutionStatus.COMPLETED || status == NodeExecutionStatus.SKIPPED)
            terminal.put(
                    node.getId(),
                    new WorkflowResumeState.ResumedNode(status == NodeExecutionStatus.COMPLETED, result.getHandle()));
    }

    public synchronized NodeResult suspend(
            ExecutionContext parent,
            String nodeId,
            WorkflowRunResult result,
            int index,
            String collectionKey,
            List<?> outputs) {
        var pool = child.getPool().snapshot();
        var runs = new LinkedHashSet<String>();
        var tasks = new ArrayList<Map<String, String>>();
        pool.forEach((id, values) -> {
            if (!attempts.containsKey(id) || terminal.containsKey(id)) return;
            if (values.get("_a2aPeer") instanceof String peer && values.get("taskId") instanceof String task)
                tasks.add(Map.of("_a2aPeer", peer, "taskId", task));
            if (values.get("_childRemoteTasks") instanceof List<?> nestedTasks) {
                for (var item : nestedTasks)
                    if (item instanceof Map<?, ?> entry)
                        tasks.add(Map.of(
                                "_a2aPeer",
                                entry.get("_a2aPeer").toString(),
                                "taskId",
                                entry.get("taskId").toString()));
            }
            if (values.get("_agentRunId") instanceof String run) runs.add(run);
            if (values.get("_childAgentRuns") instanceof List<?> nested) nested.forEach(r -> runs.add(r.toString()));
        });
        var values = parent.getPool().namespace(nodeId);
        if (values.containsKey("_activeChildBindings")) values.remove("_activeChildBindings");
        parent.getPool().put(nodeId, "_childAgentRuns", List.copyOf(runs));
        parent.getPool().put(nodeId, "_childRemoteTasks", List.copyOf(tasks));
        parent.checkpointIteration(
                nodeId,
                Map.of(
                        "nextIndex",
                        index,
                        collectionKey,
                        new ArrayList<>(outputs),
                        "childRunId",
                        runId,
                        "waitingNode",
                        result.getWaitingNodeId(),
                        "childState",
                        new WorkflowResumeState(terminal, pool, attempts, child.getIterationCursors())));
        return NodeResult.waiting(result.getWaitRequest());
    }
}
