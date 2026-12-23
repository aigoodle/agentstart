package io.aigoodle.model.provider;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.embedding.EmbeddingModel;

/**
 * 平台模型构建 SPI。供应商负责模型目录与端点规则，后端负责协议选择和对象转换。
 * 实现必须使用传入的租户端点，不得将凭证写入全局配置。可由宿主注入，或通过 Java SPI 发现。
 */
public interface ModelBackend {
    ChatModel chat(ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName);

    EmbeddingModel embedding(ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName);
}
