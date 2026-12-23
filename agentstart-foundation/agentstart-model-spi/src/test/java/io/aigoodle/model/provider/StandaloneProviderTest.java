package io.aigoodle.model.provider;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.model.enums.ModelType;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 供应商可在没有运行时、数据库和管理服务的类路径上独立发布。 */
class StandaloneProviderTest {
    @Test
    void endpointDiagnosticsNeverExposeCredentialsOrProperties() {
        var endpoint = ModelEndpoint.builder()
                .apiKey("secret-value")
                .properties(java.util.Map.of("token", "private-token"))
                .build();
        assertFalse(endpoint.toString().contains("secret-value"));
        assertFalse(endpoint.toString().contains("private-token"));
    }

    @Test
    void catalogWorksWithoutAnInferenceBackend() {
        var provider = new AbstractModelProvider() {
            public String getName() {
                return "sample";
            }

            public Set<ModelType> supportedModelTypes() {
                return Set.of(ModelType.LLM);
            }

            public CredentialSchema credentialSchema() {
                return CredentialSchema.of();
            }
        };
        assertTrue(provider.supports(ModelType.LLM));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.agentscope.core.model.Model"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.aigoodle.model.service.ModelService"));
        assertThrows(
                ClassNotFoundException.class, () -> Class.forName("com.baomidou.mybatisplus.core.mapper.BaseMapper"));
        assertTrue(assertThrows(IllegalStateException.class, provider::backend)
                .getMessage()
                .contains("ModelBackend"));
    }
}
