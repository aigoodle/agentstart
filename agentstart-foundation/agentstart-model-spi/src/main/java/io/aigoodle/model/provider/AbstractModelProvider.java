package io.aigoodle.model.provider;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.model.enums.ModelType;
import java.util.Objects;
import java.util.ServiceLoader;

/**
 * 供应商可只实现支持的模型类型。共享后端延迟到第一次创建需要它的模型时再加载。
 * 纯目录或只提供图像、视频能力的供应商不需要安装聊天 SDK。
 */
public abstract class AbstractModelProvider implements ModelProvider {

    @Override
    public ChatModel createChatModel(ModelEndpoint endpoint) {
        throw new UnsupportedOperationException(getName() + " does not support model type " + ModelType.LLM);
    }

    @Override
    public EmbeddingModel createEmbeddingModel(ModelEndpoint endpoint) {
        throw new UnsupportedOperationException(getName() + " does not support model type " + ModelType.TEXT_EMBEDDING);
    }

    // 只缓存无状态后端，不共享租户凭证或模型实例。目录查询无需加载推理 SDK。
    private volatile ModelBackend backend;

    /** 宿主显式装配优先。Spring 在注册供应商时绑定，普通 Java 应用也可直接指定。 */
    public final synchronized void setModelBackend(ModelBackend backend) {
        this.backend = Objects.requireNonNull(backend);
    }

    protected final ModelBackend backend() {
        ModelBackend current = backend;
        if (current != null) return current;
        synchronized (this) {
            if (backend == null) {
                var implementations =
                        ServiceLoader.load(ModelBackend.class).stream().iterator();
                if (!implementations.hasNext()) {
                    throw new IllegalStateException("未找到 ModelBackend，请引入模型适配模块或显式指定后端");
                }
                var selected = implementations.next();
                // 禁止按 classpath 顺序隐式选择，避免把租户请求路由到错误的后端。
                if (implementations.hasNext()) {
                    throw new IllegalStateException("发现多个 ModelBackend，请显式指定后端");
                }
                backend = selected.get();
            }
            return backend;
        }
    }

    protected void requireApiKey(ModelEndpoint endpoint) {
        if (endpoint.getApiKey() == null || endpoint.getApiKey().isBlank()) {
            throw new IllegalArgumentException("Provider '" + getName() + "' requires an api key");
        }
    }
}
