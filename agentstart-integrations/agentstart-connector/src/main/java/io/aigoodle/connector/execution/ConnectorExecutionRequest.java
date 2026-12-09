package io.aigoodle.connector.execution;

import io.aigoodle.connector.ConnectorKey;
import java.util.Map;

public record ConnectorExecutionRequest(
        ConnectorKey connector,
        String actionId,
        String installationId,
        String connectionId,
        Map<String, Object> arguments,
        ConnectorExecutionContext context) {

    public ConnectorExecutionRequest {
        if (connector == null) throw new IllegalArgumentException("connector is required");
        if (actionId == null || actionId.isBlank()) throw new IllegalArgumentException("actionId is required");
        // Designer defaults and legacy checkpoints encode optional IDs as empty strings.
        // Treat those exactly like omitted IDs before installation/connection lookup.
        installationId = optionalId(installationId);
        connectionId = optionalId(connectionId);
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
        context = context == null ? ConnectorExecutionContext.anonymous() : context;
    }

    private static String optionalId(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
