package io.aigoodle.model.runtime;

/**
 * 按租户和模型标识解析已配置的调用客户端。业务方无需读取供应商凭证或依赖模型管理服务。
 * 实现负责校验租户归属，并在返回客户端之前应用计量、审计等装饰器。
 */
@FunctionalInterface
public interface ModelClientProvider {
    ModelClient getModelClient(String tenantId, String modelId);
}
