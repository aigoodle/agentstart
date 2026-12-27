package io.aigoodle.plugin.runtime;

import io.aigoodle.connector.ConnectorException;
import io.aigoodle.connector.connection.ConnectorConnectionService;
import io.aigoodle.connector.connection.ConnectorConnectionService.ResolvedConnection;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.connector.installation.ConnectorInstallationService;
import java.util.Map;

/** Code plugins are global; stored records only bind tenant-owned configuration to a plugin. */
public class StoredPluginConnectionResolver implements PluginConnectionResolver {
    private final ConnectorInstallationService installations;
    private final ConnectorConnectionService connections;
    private final io.aigoodle.connector.registry.ConnectorRegistry registry;

    public StoredPluginConnectionResolver(
            ConnectorInstallationService installations, ConnectorConnectionService connections) {
        this(installations, connections, null);
    }

    public StoredPluginConnectionResolver(
            ConnectorInstallationService installations,
            ConnectorConnectionService connections,
            io.aigoodle.connector.registry.ConnectorRegistry registry) {
        this.installations = installations;
        this.connections = connections;
        this.registry = registry;
    }

    @Override
    public ResolvedConnection resolve(ConnectorExecutionRequest request) {
        // Never trust a workflow's legacy installationId to select tenant configuration.
        // The execution gateway validates the registered plugin/action independently.
        var action = registry == null ? null : registry.get(request.connector()).action(request.actionId());
        boolean requireEnabled =
                action != null && Boolean.TRUE.equals(action.metadata().get("requireEnabledInstallation"));
        var bindings = installations.list(request.context().tenantId()).stream()
                .filter(item -> item.provider().equals(request.connector().provider())
                        && item.connectorId().equals(request.connector().connectorId()))
                .filter(item -> !requireEnabled || item.enabled())
                .map(ConnectorInstallationService.InstallationView::id)
                .collect(java.util.stream.Collectors.toSet());
        if (requireEnabled && bindings.isEmpty()) {
            throw new ConnectorException("plugin_installation_unavailable", "请启用插件并配置默认连接");
        }
        if (request.connectionId() != null) {
            var selected = connections.list(request.context().tenantId()).stream()
                    .filter(item ->
                            item.id().equals(request.connectionId()) && bindings.contains(item.installationId()))
                    .findFirst()
                    .orElseThrow(() -> new ConnectorException("plugin_connection_mismatch", "连接配置不属于当前租户的此插件"));
            return connections.resolve(selected.id(), request.context().tenantId(), selected.installationId());
        }
        // Only registered actions may opt into tenant-level default configuration.
        if (action != null && Boolean.TRUE.equals(action.metadata().get("useDefaultConnection"))) {
            var defaults = connections.list(request.context().tenantId()).stream()
                    .filter(item -> bindings.contains(item.installationId()) && "CONFIGURED".equals(item.status()))
                    .toList();
            if (defaults.size() > 1) {
                defaults = defaults.stream()
                        .filter(ConnectorConnectionService.ConnectionView::defaultConnection)
                        .toList();
                if (defaults.size() != 1)
                    throw new ConnectorException("plugin_default_connection_ambiguous", "插件有多个配置，请设置默认连接或显式选择连接");
            }
            if (defaults.size() == 1)
                return connections.resolve(
                        defaults.getFirst().id(),
                        request.context().tenantId(),
                        defaults.getFirst().installationId());
        }
        return new ResolvedConnection(Map.of(), Map.of());
    }
}
