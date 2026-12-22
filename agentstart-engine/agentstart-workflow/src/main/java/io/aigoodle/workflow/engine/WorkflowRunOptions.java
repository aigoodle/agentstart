package io.aigoodle.workflow.engine;

import java.time.Duration;

/** Resource and deadline policy for one execution. */
public record WorkflowRunOptions(
        Duration workflowTimeout,
        Duration defaultNodeTimeout,
        int maxConcurrency,
        RunCancellationToken cancellationToken,
        String runId,
        String resourceTenantId,
        String appId,
        java.util.Map<String, Object> telemetryMetadata) {

    public WorkflowRunOptions(
            Duration workflowTimeout,
            Duration defaultNodeTimeout,
            int maxConcurrency,
            RunCancellationToken cancellationToken,
            String runId,
            String resourceTenantId,
            String appId) {
        this(
                workflowTimeout,
                defaultNodeTimeout,
                maxConcurrency,
                cancellationToken,
                runId,
                resourceTenantId,
                appId,
                java.util.Map.of());
    }

    public WorkflowRunOptions(
            Duration workflowTimeout,
            Duration defaultNodeTimeout,
            int maxConcurrency,
            RunCancellationToken cancellationToken,
            String runId,
            String resourceTenantId) {
        this(workflowTimeout, defaultNodeTimeout, maxConcurrency, cancellationToken, runId, resourceTenantId, null);
    }

    public WorkflowRunOptions(
            Duration workflowTimeout,
            Duration defaultNodeTimeout,
            int maxConcurrency,
            RunCancellationToken cancellationToken,
            String runId) {
        this(workflowTimeout, defaultNodeTimeout, maxConcurrency, cancellationToken, runId, null);
    }

    public WorkflowRunOptions(
            Duration workflowTimeout,
            Duration defaultNodeTimeout,
            int maxConcurrency,
            RunCancellationToken cancellationToken) {
        this(workflowTimeout, defaultNodeTimeout, maxConcurrency, cancellationToken, null);
    }

    public WorkflowRunOptions {
        telemetryMetadata = telemetryMetadata == null ? java.util.Map.of() : java.util.Map.copyOf(telemetryMetadata);
        if (workflowTimeout == null || workflowTimeout.isNegative() || workflowTimeout.isZero())
            throw new IllegalArgumentException("workflowTimeout must be positive");
        if (defaultNodeTimeout == null || defaultNodeTimeout.isNegative() || defaultNodeTimeout.isZero())
            throw new IllegalArgumentException("defaultNodeTimeout must be positive");
        if (maxConcurrency < 1) throw new IllegalArgumentException("maxConcurrency must be positive");
        if (cancellationToken == null) cancellationToken = new RunCancellationToken();
    }

    public static WorkflowRunOptions defaults() {
        return new WorkflowRunOptions(Duration.ofMinutes(5), Duration.ofMinutes(1), 64, new RunCancellationToken());
    }

    /** Budget the standard workflow deadline for explicitly configured plugin calls. */
    public static WorkflowRunOptions defaults(io.aigoodle.workflow.graph.WorkflowGraph graph) {
        var defaults = defaults();
        if (graph == null || graph.getNodes() == null) return defaults;
        long seconds = 120; // Leave time for prompt preparation and storing generated files.
        boolean configured = false;
        for (var node : graph.getNodes()) {
            if (node != null && node.getType() == io.aigoodle.workflow.graph.NodeType.AGENT) {
                long duration = node.getInt("timeoutMillis", 0) > 0
                        ? (node.getInt("timeoutMillis", 0) + 999L) / 1000
                        : node.getInt("timeoutSeconds", 0);
                if (duration > 0) configured = true;
                seconds +=
                        duration > 0 ? duration : defaults.defaultNodeTimeout().toSeconds();
                continue;
            }
            if (node == null
                    || node.getType() != io.aigoodle.workflow.graph.NodeType.CONNECTOR
                    || !"plugin".equals(node.getString("provider"))) continue;
            long nodeSeconds = Math.max(60, (node.getInt("timeoutMillis", 0) + 999L) / 1000);
            if (node.getInt("timeoutMillis", 0) > 0) configured = true;
            if ("media.image".equals(node.getString("connectorId")) && "generate".equals(node.getString("actionId"))) {
                var parameters = new java.util.LinkedHashMap<String, Object>();
                if (node.get("inputs") instanceof java.util.Map<?, ?> inputs && inputs.containsKey("timeoutSeconds")) {
                    parameters.put("timeoutSeconds", inputs.get("timeoutSeconds"));
                    configured = true;
                    nodeSeconds = Math.max(
                            nodeSeconds,
                            io.aigoodle.model.image.ImageModelTimeout.resolve(parameters)
                                            .toSeconds()
                                    + 30);
                } else if (node.getInt("timeoutMillis", 0) <= 0) nodeSeconds = 180;
            }
            seconds += nodeSeconds;
        }
        if (!configured || seconds <= defaults.workflowTimeout().toSeconds()) return defaults;
        return new WorkflowRunOptions(
                Duration.ofSeconds(seconds),
                defaults.defaultNodeTimeout(),
                defaults.maxConcurrency(),
                defaults.cancellationToken());
    }

    public WorkflowRunOptions withRunId(String value) {
        return new WorkflowRunOptions(
                workflowTimeout,
                defaultNodeTimeout,
                maxConcurrency,
                cancellationToken,
                value,
                resourceTenantId,
                appId,
                telemetryMetadata);
    }

    public WorkflowRunOptions withAppId(String value) {
        return new WorkflowRunOptions(
                workflowTimeout,
                defaultNodeTimeout,
                maxConcurrency,
                cancellationToken,
                runId,
                resourceTenantId,
                value,
                telemetryMetadata);
    }

    public WorkflowRunOptions withResourceTenantId(String value) {
        return new WorkflowRunOptions(
                workflowTimeout,
                defaultNodeTimeout,
                maxConcurrency,
                cancellationToken,
                runId,
                value,
                appId,
                telemetryMetadata);
    }

    public WorkflowRunOptions withTelemetryMetadata(java.util.Map<String, Object> values) {
        return new WorkflowRunOptions(
                workflowTimeout,
                defaultNodeTimeout,
                maxConcurrency,
                cancellationToken,
                runId,
                resourceTenantId,
                appId,
                values);
    }
}
