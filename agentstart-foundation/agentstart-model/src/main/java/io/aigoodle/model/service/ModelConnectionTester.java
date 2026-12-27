package io.aigoodle.model.service;

import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.runtime.ModelInstanceFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Executes the bounded, user-facing connectivity check for a configured model. */
public class ModelConnectionTester {

    private static final Logger logger = LoggerFactory.getLogger(ModelConnectionTester.class);
    private static final int MAX_CHAT_SNIPPET_LENGTH = 200;

    private final ModelProviderRegistry providerRegistry;
    private final ModelInstanceFactory instanceFactory;

    public ModelConnectionTester(ModelProviderRegistry providerRegistry, ModelInstanceFactory instanceFactory) {
        this.providerRegistry = providerRegistry;
        this.instanceFactory = instanceFactory;
    }

    public Map<String, Object> test(ModelEntity model, ModelEndpoint endpoint) {
        long startedAtNanos = System.nanoTime();
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            addSuccessfulProbe(result, endpoint);
            result.put("ok", true);
        } catch (RuntimeException connectionFailure) {
            logger.warn("Model {} connection test failed: {}", model.getId(), connectionFailure.getMessage());
            result.put("ok", false);
            result.put("error", connectionFailure.getMessage());
        }
        result.put("latencyMs", elapsedMilliseconds(startedAtNanos));
        return result;
    }

    private void addSuccessfulProbe(Map<String, Object> result, ModelEndpoint endpoint) {
        if (endpoint.getModelType() == ModelType.TTS || endpoint.getModelType() == ModelType.SPEECH2TEXT) {
            providerRegistry.resolve(endpoint.getTenantId(), endpoint.getProviderName(), endpoint.getModelType())
                    .createSpeechModel(endpoint);
            result.put("kind", "speech_configuration");
            result.put("verifiedRemote", false);
            result.put("message", "语音模型已通过本地配置校验，未发送音频或验证远端权限");
            return;
        }
        if (endpoint.getModelType() == ModelType.VIDEO) {
            providerRegistry
                    .get(endpoint.getProviderName())
                    .createVideoModel(endpoint)
                    .parameterSchema();
            result.put("kind", "video_configuration");
            result.put("verifiedRemote", false);
            result.put(
                    "message",
                    "Configuration validated locally. Run an explicit video generation to verify vendor access; no paid task was submitted.");
            return;
        }
        if (endpoint.getModelType() == ModelType.LLM) {
            result.put("kind", "chat");
            result.put("snippet", chatSnippet(endpoint));
            return;
        }
        if (endpoint.getModelType() == ModelType.TEXT_EMBEDDING) {
            result.put("kind", "embedding");
            result.put("dimensions", embeddingDimensions(endpoint));
            return;
        }
        result.put("kind", "unsupported");
        result.put("message", "Test not supported for " + endpoint.getModelType());
    }

    private String chatSnippet(ModelEndpoint endpoint) {
        try (var instance = instanceFactory.build(endpoint)) {
            String reply = instance.getChatClient().prompt().user("ping").call().content();
            if (reply == null) {
                return "";
            }
            return reply.substring(0, Math.min(MAX_CHAT_SNIPPET_LENGTH, reply.length()));
        }
    }

    private int embeddingDimensions(ModelEndpoint endpoint) {
        // 连通性验证必须使用本次提交的配置，不能复用旧密钥对应的缓存客户端。
        try (var instance = instanceFactory.build(endpoint)) {
            var response = instance.getEmbeddingModel().embed("connection test").block();
            if (response == null) throw new IllegalStateException("向量模型未返回结果");
            var vector = response.getEmbedding();
            return vector == null ? 0 : vector.length;
        }
    }

    private static long elapsedMilliseconds(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000;
    }
}
