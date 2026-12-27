package io.aigoodle.connector.connection;

import io.aigoodle.connector.ConnectorKey;
import java.util.Map;

/** A connector may validate stored configuration and expose explicitly safe fields to its editor. */
public interface ConnectorConfigurationPolicy {
    ConnectorKey key();

    void validate(Map<String, Object> config, Map<String, Object> credentials);

    default Map<String, Object> publicConfiguration(Map<String, Object> config) {
        return Map.of();
    }
}
