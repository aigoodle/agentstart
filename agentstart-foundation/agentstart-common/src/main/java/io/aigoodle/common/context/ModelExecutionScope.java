package io.aigoodle.common.context;

/** Trusted runtime attribution for model calls; independent of resource-tenant lookups. */
public final class ModelExecutionScope implements AutoCloseable {
    public record Attribution(String tenantId, String appId, String conversationId, String runId, String nodeId) {
        public Attribution(String tenantId, String appId) {
            this(tenantId, appId, null, null, null);
        }
    }

    public static final String CONTEXT_KEY = "agentstart.model-attribution";

    public static void setCurrent(Attribution value) {
        if (value == null) CURRENT.remove();
        else CURRENT.set(value);
    }

    private static final ThreadLocal<Attribution> CURRENT = new ThreadLocal<>();
    private final Attribution previous;

    private ModelExecutionScope(String tenantId, String appId, String conversationId, String runId, String nodeId) {
        previous = CURRENT.get();
        CURRENT.set(new Attribution(tenantId, appId, conversationId, runId, nodeId));
    }

    public static ModelExecutionScope open(String tenantId, String appId) {
        Attribution parent = CURRENT.get();
        return new ModelExecutionScope(
                tenantId,
                appId,
                parent == null ? null : parent.conversationId(),
                parent == null ? null : parent.runId(),
                parent == null ? null : parent.nodeId());
    }

    public static ModelExecutionScope open(
            String tenantId, String appId, String conversationId, String runId, String nodeId) {
        return new ModelExecutionScope(tenantId, appId, conversationId, runId, nodeId);
    }

    public static Attribution current() {
        return CURRENT.get();
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
