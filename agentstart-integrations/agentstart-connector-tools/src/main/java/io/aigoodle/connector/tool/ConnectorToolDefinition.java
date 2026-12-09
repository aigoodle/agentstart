package io.aigoodle.connector.tool;

import io.aigoodle.connector.ConnectorActionDefinition;
import io.aigoodle.connector.ConnectorDefinition;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.connector.execution.ConnectorExecutionGateway;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.connector.execution.ConnectorResult;
import io.aigoodle.tool.ContextualToolDefinition;
import io.aigoodle.tool.ToolMetadata;
import io.aigoodle.tool.execution.ToolExecutionContext;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Exposes one provider-neutral connector action as a model-callable tool. */
public final class ConnectorToolDefinition implements ContextualToolDefinition, ToolMetadata {
    private final ConnectorDefinition connector;
    private final ConnectorActionDefinition action;
    private final ConnectorExecutionGateway gateway;
    private final long pollMillis;

    public ConnectorToolDefinition(
            ConnectorDefinition connector, ConnectorActionDefinition action, ConnectorExecutionGateway gateway) {
        this(connector, action, gateway, 3000);
    }

    ConnectorToolDefinition(
            ConnectorDefinition connector,
            ConnectorActionDefinition action,
            ConnectorExecutionGateway gateway,
            long pollMillis) {
        this.connector = connector;
        this.action = action;
        this.gateway = gateway;
        this.pollMillis = pollMillis;
    }

    @Override
    public String name() {
        return sanitize("connector__" + connector.key().provider() + "__"
                + connector.key().connectorId() + "__" + action.id());
    }

    @Override
    public String description() {
        return action.description();
    }

    @Override
    public String inputSchema() {
        return action.inputSchema();
    }

    @Override
    public boolean idempotent() {
        return action.idempotent();
    }

    @Override
    public Duration timeout() {
        Duration timeout = action.timeout();
        if (action.metadata().get("workflowNode") instanceof Map<?, ?> workflow
                && workflow.get("taskTimeoutSeconds") instanceof Number seconds
                && seconds.longValue() > 0) {
            Duration taskTimeout = Duration.ofSeconds(Math.min(86400, seconds.longValue()));
            if (timeout == null || taskTimeout.compareTo(timeout) > 0) timeout = taskTimeout;
        }
        return timeout;
    }

    @Override
    public Map<String, Object> metadata() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("label", connector.name() + " / " + action.name());
        values.put("category", "Connector");
        if (connector.icon() != null) values.put("icon", connector.icon());
        values.put("provider", connector.key().provider());
        values.put("connectorId", connector.key().connectorId());
        values.put("actionId", action.id());
        values.put("riskLevel", action.riskLevel().name());
        if (action.metadata().get("uiSchema") != null)
            values.put("uiSchema", action.metadata().get("uiSchema"));
        return Map.copyOf(values);
    }

    @Override
    public Object execute(Map<String, Object> arguments, ToolExecutionContext toolContext) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.putAll(toolContext.metadata());
        if (toolContext.conversationId() != null) {
            attributes.put("conversationId", toolContext.conversationId());
        }
        attributes.put("tool", name());
        String executionId = toolContext.executionId();
        if (executionId == null || executionId.isBlank())
            executionId = java.util.UUID.randomUUID().toString();
        if (attributes.get("tool_call_id") instanceof String call && !call.isBlank()) executionId += ":" + call;
        ConnectorExecutionContext context = new ConnectorExecutionContext(
                executionId,
                toolContext.tenantId(),
                toolContext.ownerId(),
                null,
                null,
                toolContext.executionId(),
                null,
                attributes);
        checkInterrupted();
        Duration waitTimeout = timeout() == null ? Duration.ofSeconds(30) : timeout();
        long deadline = System.nanoTime() + waitTimeout.toNanos();
        ConnectorResult result = gateway.execute(
                new ConnectorExecutionRequest(connector.key(), action.id(), null, null, arguments, context));
        int queryFailures = 0;
        while (result.success() && result.metadata().get("pluginTask") != null) {
            Object pending = result.metadata().get("pluginTask");
            if (!(pending instanceof Map<?, ?>))
                throw new io.aigoodle.connector.ConnectorException(
                        "plugin_task_invalid", "Plugin returned an invalid task handle");
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0)
                throw new io.aigoodle.connector.ConnectorException(
                        "plugin_task_timeout", "生成任务等待超时；任务可能仍在处理，请查询原任务，不要重复提交生成。");
            checkInterrupted();
            long delay = pollDelay(pollMillis, pending, queryFailures);
            try {
                if (delay > 0) Thread.sleep(Math.min(delay, Math.max(1, remaining / 1_000_000)));
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new io.aigoodle.connector.ConnectorException(
                        "plugin_task_cancelled", "Tool task wait cancelled", cancelled);
            }
            checkInterrupted();
            if (System.nanoTime() >= deadline) continue;
            var queryAttributes = new LinkedHashMap<>(attributes);
            queryAttributes.put("pluginTask", pending);
            queryAttributes.put("pluginTaskOperation", "QUERY");
            var queryContext = new ConnectorExecutionContext(
                    context.executionId(),
                    context.tenantId(),
                    context.userId(),
                    context.agentId(),
                    context.workflowId(),
                    context.runId(),
                    context.nodeId(),
                    queryAttributes);
            var reply = gateway.execute(
                    new ConnectorExecutionRequest(connector.key(), action.id(), null, null, arguments, queryContext));
            // Only retry queries. Never resubmit an expensive generation after a transient polling failure.
            if (!reply.success() && reply.error() != null && reply.error().retryable() && ++queryFailures <= 3)
                continue;
            queryFailures = 0;
            result = reply;
        }
        if (!result.success()) {
            throw new io.aigoodle.connector.ConnectorException(
                    result.error() == null ? "connector_failed" : result.error().code(),
                    result.error() == null
                            ? "Plugin task failed"
                            : result.error().message());
        }
        return result.data() != null ? result.data() : result.content();
    }

    /** Bounded polling, honoring provider scheduling without spinning on stale timestamps. */
    static long pollDelay(long intervalMillis, Object pending, int queryFailures) {
        if (intervalMillis == 0) return 0;
        long delay = Math.min(60000, intervalMillis * (1L << Math.min(3, Math.max(0, queryFailures))));
        // PluginTask may be a record on the first response and a JSON map after persistence.
        if (pending instanceof Map<?, ?> envelope && envelope.get("task") != null) {
            var task = io.aigoodle.common.util.JsonUtils.mapper().convertValue(envelope.get("task"), Map.class);
            if (task.get("nextPollAt") instanceof String timestamp) {
                try {
                    delay = Math.max(
                            delay,
                            Math.min(
                                    60000,
                                    Duration.between(java.time.Instant.now(), java.time.Instant.parse(timestamp))
                                            .toMillis()));
                } catch (java.time.format.DateTimeParseException ignored) {
                    // Malformed provider timestamps use our bounded default interval.
                }
            }
        }
        return delay;
    }

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted())
            throw new io.aigoodle.connector.ConnectorException("plugin_task_cancelled", "Tool task wait cancelled");
    }

    private static String sanitize(String value) {
        String normalized = value.replaceAll("[^A-Za-z0-9_-]", "_");
        return normalized.length() <= 64 ? normalized : normalized.substring(0, 64);
    }
}
