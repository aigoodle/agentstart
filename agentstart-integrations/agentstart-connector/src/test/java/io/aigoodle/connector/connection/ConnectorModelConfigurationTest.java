package io.aigoodle.connector.connection;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.common.crypto.*;
import io.aigoodle.connector.persistence.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConnectorModelConfigurationTest {
    @Test
    void returnsOnlyPublicDefaultModelIdentityAndNeverCredentialsOrOtherConfig() {
        var mapper = mock(ConnectorConnectionMapper.class);
        var codec = new TenantSecretCodec(new AesGcmTextEncryptor("test-model-configuration"));
        var entity = new ConnectorConnectionEntity();
        entity.setId("config");
        entity.setTenantId("tenant-a");
        entity.setEncryptedConfig(codec.encode(
                "tenant-a",
                Map.of(
                        "defaultModel",
                        Map.of(
                                "providerName",
                                "qwen",
                                "modelName",
                                "wan2.6-t2v",
                                "modelType",
                                "VIDEO",
                                "apiKey",
                                "must-never-return",
                                "extra",
                                Map.of("token", "secret")),
                        "ttsModel", Map.of("modelName", "tts", "apiKey", "must-never-return"),
                        "sttModel", Map.of("modelName", "stt", "baseUrl", "must-never-return"),
                        "secretOption",
                        "must-never-return")));
        entity.setEncryptedCredentials("must-never-decrypt");
        when(mapper.selectOne(any())).thenReturn(entity);
        var result = new ConnectorConnectionService(mapper, codec).modelConfiguration("config", "tenant-a");
        assertThat(result)
                .isEqualTo(Map.of(
                        "defaultModel",
                        Map.of("providerName", "qwen", "modelName", "wan2.6-t2v", "modelType", "VIDEO"),
                        "ttsModel", Map.of("modelName", "tts"),
                        "sttModel", Map.of("modelName", "stt")));
        assertThat(result.toString()).doesNotContain("secret", "apiKey", "token", "must-never");
    }

    @Test
    void missingOrForeignTenantConnectionCannotBeRead() {
        var service =
                new ConnectorConnectionService(mock(ConnectorConnectionMapper.class), mock(TenantSecretCodec.class));
        assertThatThrownBy(() -> service.modelConfiguration("foreign-config", "tenant-b"))
                .hasMessageContaining("not found");
    }
}
