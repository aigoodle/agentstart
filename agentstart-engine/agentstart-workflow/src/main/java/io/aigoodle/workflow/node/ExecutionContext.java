package io.aigoodle.workflow.node;

import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.engine.RunCancellationToken;
import io.aigoodle.workflow.variable.VariablePool;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import lombok.Data;

/**
 * Per-run state shared with every node executor: the variable pool plus run-level
 * identifiers and a step recorder for observability.
 */
@Data
public class ExecutionContext {

    private final VariablePool pool = new VariablePool();
    private io.aigoodle.telemetry.api.ObservationTracer observationTracer =
            io.aigoodle.telemetry.api.ObservationTracer.NOOP;
    private String runId;
    private String appId;
    private boolean iterationItem;
    private boolean organizationDispatchEnabled;
    private boolean answerOwnsStream;
    private String conversationId;
    private String tenantId;
    /** Trusted execution option, never populated from client inputs or node settings. */
    private String resourceTenantId;

    public String resourceTenant() {
        return resourceTenantId == null || resourceTenantId.isBlank() ? tenantId : resourceTenantId;
    }

    /** Scope only configuration/model/knowledge operations; business actions keep tenantId. */
    public <T> T withResourceTenant(java.util.function.Supplier<T> action) {
        String resource = resourceTenant();
        var caller = io.aigoodle.common.context.UserContextHolder.get();
        if (resource == null || resource.equals(io.aigoodle.common.context.UserContextHolder.currentTenantId()))
            return action.get();
        var reader = io.aigoodle.common.context.CurrentUser.builder()
                .tenantId(resource)
                .userId(caller == null ? userId : caller.getUserId())
                .build();
        return io.aigoodle.common.context.UserContextHolder.callAs(reader, action);
    }

    private String userId;
    /** Authenticated caller propagated explicitly across virtual-thread boundaries. */
    private io.aigoodle.common.context.CurrentUser executionUser;

    private RunCancellationToken cancellationToken;
    private Map<String, Object> iterationCursors = new java.util.concurrent.ConcurrentHashMap<>();
    private BiConsumer<String, Object> iterationProgressListener = (nodeId, cursor) -> {};

    private BiConsumer<String, Map<String, String>> bindingListener = (nodeId, binding) -> {};

    /** Persist the identity before a new Agent run or A2A submission can make a business call. */
    public void bindAgent(String nodeId, String key, String id) {
        throwIfCancelled();
        pool.put(nodeId, key, id);
        bindingListener.accept(nodeId, Map.of(key, id));
    }

    public Object iterationCursor(String nodeId) {
        return iterationCursors.get(nodeId);
    }

    public void checkpointIteration(String nodeId, Object cursor) {
        if (cursor instanceof Map<?, ?> map && !map.containsKey("childState")) {
            var saved = pool.namespace(nodeId);
            if (saved.containsKey("_activeChildBindings")) saved.remove("_activeChildBindings");
            if (saved.containsKey("_childRemoteTasks")) saved.remove("_childRemoteTasks");
            if (saved.containsKey("_childAgentRuns")) saved.remove("_childAgentRuns");
        }
        iterationCursors.put(nodeId, cursor);
        iterationProgressListener.accept(nodeId, cursor);
    }

    public void throwIfCancelled() {
        if (cancellationToken != null) cancellationToken.throwIfCancelled();
    }

    /** The inputs the workflow was started with (seeded by the START node). */
    private final Map<String, Object> inputs = new HashMap<>();

    private final List<StepRecord> steps = new ArrayList<>();

    /**
     * Optional token sink threaded from the outer caller (e.g.
     * {@code WorkflowChatGenerator} for SSE chat). Non-null +
     * {@link ChatStreamSink#isStreaming()} = LLM nodes switch to
     * {@code spec.stream().content()} and ANSWER nodes subscribe live;
     * null = classic blocking mode.
     */
    private ChatStreamSink chatSink;

    public static ExecutionContext start(Map<String, Object> inputs, String conversationId, ChatStreamSink chatSink) {
        return start(inputs, conversationId, chatSink, null);
    }

    public static ExecutionContext start(
            Map<String, Object> inputs, String conversationId, ChatStreamSink chatSink, String requestedRunId) {
        ExecutionContext context = new ExecutionContext();
        context.runId =
                requestedRunId == null ? com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr() : requestedRunId;
        context.conversationId = conversationId;
        context.chatSink = chatSink;
        if (inputs != null) {
            context.inputs.putAll(inputs);
            inputs.forEach(context.pool::setSystem);
            // The visual designer exposes START/input values under `var.*`.
            // Keep `sys.*` as the canonical engine namespace and provide this
            // compatibility alias so templates generated by the UI resolve.
            context.pool.putAll("var", inputs);
        }
        return context;
    }

    public void record(StepRecord step) {
        steps.add(step);
    }
}
