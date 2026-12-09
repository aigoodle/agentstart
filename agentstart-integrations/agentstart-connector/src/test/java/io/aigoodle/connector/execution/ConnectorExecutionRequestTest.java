package io.aigoodle.connector.execution;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.ConnectorKey;
import org.junit.jupiter.api.Test;

class ConnectorExecutionRequestTest {
    @Test
    void legacyCheckpointDeserializationNormalizesBlankIds() {
        var request = JsonUtils.convert(
                JsonUtils.parseMap(
                        """
                {"connector":{"provider":"plugin","connectorId":"media.image"},"actionId":"generate",
                 "installationId":"", "connectionId":"  ", "arguments":{}}
                """),
                ConnectorExecutionRequest.class);
        assertThat(request.installationId()).isNull();
        assertThat(request.connectionId()).isNull();
    }

    @Test
    void explicitIdsRemainExplicitAfterWhitespaceNormalization() {
        var request = new ConnectorExecutionRequest(
                new ConnectorKey("plugin", "media.image"), "generate", " install-1 ", " connection-1 ", null, null);
        assertThat(request.installationId()).isEqualTo("install-1");
        assertThat(request.connectionId()).isEqualTo("connection-1");
    }
}
