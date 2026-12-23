package io.aigoodle.model.runtime;

import io.aigoodle.model.enums.ModelType;

/**
 * 供运行时按资源租户解析已治理的模型实例。目录落库、授权和凭证解密均留在宿主实现。
 * 业务直接调用模型时优先使用 {@link ModelClientProvider}。
 */
public interface ModelInstanceResolver {
    ModelInstance getDefaultInstance(String tenantId, ModelType type);

    ModelInstance getChatInstance(String tenantId, String provider, String modelName);
}
