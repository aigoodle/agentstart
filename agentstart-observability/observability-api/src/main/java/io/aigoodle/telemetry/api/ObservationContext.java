package io.aigoodle.telemetry.api;

import java.util.concurrent.Callable;

public final class ObservationContext implements AutoCloseable {
    private static final ThreadLocal<TraceContext> CURRENT = new ThreadLocal<>();
    public static final String CONTEXT_KEY = "agentstart.observation";
    private static final java.util.List<String> MDC_KEYS = java.util.List.of(
            "agentTraceId", "agentObservationId", "agentRunId", "workflowRunId", "agentNodeId", "agentTenantId");
    private final java.util.Map<String, String> previousMdc = new java.util.HashMap<>();
    private final TraceContext previous;

    private ObservationContext(TraceContext context) {
        previous = CURRENT.get();
        for (String key : MDC_KEYS) previousMdc.put(key, org.slf4j.MDC.get(key));
        setCurrent(context);
    }

    /** Context-propagation accessor; scopes should normally use open/close. */
    public static void setCurrent(TraceContext context) {
        if (context == null) CURRENT.remove();
        else CURRENT.set(context);
        for (String key : MDC_KEYS) org.slf4j.MDC.remove(key);
        if (context == null) return;
        putMdc("agentTraceId", context.traceId());
        putMdc("agentObservationId", context.runId());
        putMdc("agentRunId", context.metadata().get("agent_run_id"));
        putMdc("workflowRunId", context.metadata().get("workflow_execution_id"));
        putMdc("agentNodeId", context.metadata().get("node_id"));
        putMdc("agentTenantId", context.metadata().get("tenant_id"));
    }

    private static void putMdc(String key, Object value) {
        if (value != null) org.slf4j.MDC.put(key, value.toString());
    }

    public static ObservationContext open(TraceContext context) {
        return new ObservationContext(context);
    }

    public static TraceContext current() {
        return CURRENT.get();
    }

    public static Runnable wrap(Runnable task) {
        TraceContext captured = current();
        return () -> {
            try (var scope = open(captured)) {
                task.run();
            }
        };
    }

    public static <T> Callable<T> wrap(Callable<T> task) {
        TraceContext captured = current();
        return () -> {
            try (var scope = open(captured)) {
                return task.call();
            }
        };
    }

    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
        for (String key : MDC_KEYS) {
            String value = previousMdc.get(key);
            if (value == null) org.slf4j.MDC.remove(key);
            else org.slf4j.MDC.put(key, value);
        }
    }
}
