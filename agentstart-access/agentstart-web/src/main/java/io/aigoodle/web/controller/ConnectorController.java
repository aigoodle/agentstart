package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;
import static io.aigoodle.common.context.UserContextHolder.currentUserId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.connector.ConnectorDefinition;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.connector.execution.ConnectorExecutionGateway;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.connector.execution.ConnectorResult;
import io.aigoodle.connector.registry.ConnectorRegistry;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;

/** Provider-neutral catalog and direct test-execution API. */
@RestController
@ConditionalOnBean(ConnectorRegistry.class)
@RequestMapping("/connectors")
public class ConnectorController {
    private final ConnectorRegistry registry;
    private final ConnectorExecutionGateway gateway;

    public ConnectorController(ConnectorRegistry registry, ConnectorExecutionGateway gateway) {
        this.registry = registry;
        this.gateway = gateway;
    }

    @GetMapping
    public ApiResponse<List<ConnectorDefinition>> list() {
        return ApiResponse.ok(registry.all());
    }

    @GetMapping("/{provider}/{connectorId}")
    public ApiResponse<ConnectorDefinition> get(@PathVariable String provider, @PathVariable String connectorId) {
        return ApiResponse.ok(registry.get(new ConnectorKey(provider, connectorId)));
    }

    @PostMapping("/refresh")
    public ApiResponse<List<ConnectorDefinition>> refresh() {
        registry.refresh();
        return ApiResponse.ok(registry.all());
    }

    @PostMapping("/{provider}/{connectorId}/actions/{actionId}/execute")
    public ApiResponse<ConnectorResult> execute(
            @PathVariable String provider,
            @PathVariable String connectorId,
            @PathVariable String actionId,
            @RequestBody(required = false) Map<String, Object> arguments) {
        return invoke(
                provider,
                connectorId,
                actionId,
                arguments,
                java.util.UUID.randomUUID().toString(),
                Map.of("surface", "management-api"));
    }

    public record TaskQuery(String executionId, Map<String, Object> arguments, Map<String, Object> pluginTask) {}

    @PostMapping("/{provider}/{connectorId}/actions/{actionId}/tasks/query")
    public ApiResponse<ConnectorResult> queryTask(
            @PathVariable String provider,
            @PathVariable String connectorId,
            @PathVariable String actionId,
            @RequestBody TaskQuery query) {
        if (!"plugin".equals(provider)) throw new IllegalArgumentException("Task queries require a plugin");
        if (query == null || query.pluginTask() == null || query.executionId() == null)
            throw new IllegalArgumentException("Plugin task and execution ID are required");
        java.util.UUID.fromString(query.executionId());
        return invoke(
                provider,
                connectorId,
                actionId,
                query.arguments(),
                query.executionId(),
                Map.of("surface", "management-api", "pluginTask", query.pluginTask(), "pluginTaskOperation", "QUERY"));
    }

    private ApiResponse<ConnectorResult> invoke(
            String provider,
            String connectorId,
            String actionId,
            Map<String, Object> arguments,
            String executionId,
            Map<String, Object> attributes) {
        ConnectorExecutionRequest request = new ConnectorExecutionRequest(
                new ConnectorKey(provider, connectorId),
                actionId,
                null,
                null,
                arguments,
                new ConnectorExecutionContext(
                        executionId, currentTenantId(), currentUserId(), null, null, null, null, attributes));
        var result = gateway.execute(request);
        if (result.metadata().get("pluginTask") != null) {
            var metadata = new java.util.LinkedHashMap<>(result.metadata());
            metadata.put("executionId", executionId);
            result = new ConnectorResult(result.success(), result.data(), result.content(), result.error(), metadata);
        }
        return ApiResponse.ok(result);
    }
}
