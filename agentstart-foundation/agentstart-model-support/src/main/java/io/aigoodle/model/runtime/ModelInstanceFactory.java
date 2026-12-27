package io.aigoodle.model.runtime;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.registry.ModelProviderRegistry;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 按租户、端点和模型类型缓存实例。修改配置或凭证后由管理服务触发驱逐。
 * 工厂只依赖平台供应商契约，按装配顺序应用计量、审计等装饰器。
 * SDK 后端不得再建立跨租户的全局实例缓存。
 */
public class ModelInstanceFactory implements AutoCloseable {

    private record CacheKey(String tenantId, String endpointId, ModelType modelType, String implementationKey) {}

    private static final Logger log = LoggerFactory.getLogger(ModelInstanceFactory.class);

    private final ModelProviderRegistry registry;
    private final List<ChatModelDecorator> decorators;
    private final List<ChatModelDecorator> directObservations;
    private final List<EmbeddingModelDecorator> embeddingDecorators;
    private final ConcurrentHashMap<CacheKey, ModelInstance> cache = new ConcurrentHashMap<>();

    public ModelInstanceFactory(ModelProviderRegistry registry) {
        this(registry, List.of());
    }

    public ModelInstanceFactory(ModelProviderRegistry registry, List<ChatModelDecorator> decorators) {
        this(registry, decorators, List.of());
    }

    public ModelInstanceFactory(
            ModelProviderRegistry registry,
            List<ChatModelDecorator> decorators,
            List<EmbeddingModelDecorator> embeddingDecorators) {
        this.registry = registry;
        var chain = decorators == null ? List.<ChatModelDecorator>of() : List.copyOf(decorators);
        this.decorators = chain.stream()
                .filter(d -> !(d instanceof ChatModelDecorator.DirectObservation))
                .toList();
        this.directObservations = chain.stream()
                .filter(ChatModelDecorator.DirectObservation.class::isInstance)
                .toList();
        this.embeddingDecorators = embeddingDecorators == null ? List.of() : List.copyOf(embeddingDecorators);
    }

    /** 只有持久化端点才进入缓存。临时端点由调用方负责关闭，建议显式调用 build。 */
    public ModelInstance getOrCreate(ModelEndpoint endpoint) {
        // 同名临时端点可能使用不同地址和密钥，不能以供应商和模型名充当缓存身份。
        if (endpoint.getId() == null || endpoint.getId().isBlank()) return build(endpoint);
        var provider = registry.resolve(endpoint.getTenantId(), endpoint.getProviderName(), endpoint.getModelType());
        CacheKey key = new CacheKey(
                normalizeTenant(endpoint.getTenantId()),
                endpoint.getId(),
                endpoint.getModelType(),
                provider.implementationKey());
        return cache.computeIfAbsent(key, ignored -> build(endpoint, provider));
    }

    /** Build without touching the cache (e.g. credential validation / one-off calls). */
    public ModelInstance build(ModelEndpoint endpoint) {
        return build(
                endpoint,
                registry.resolve(endpoint.getTenantId(), endpoint.getProviderName(), endpoint.getModelType()));
    }

    private ModelInstance build(ModelEndpoint endpoint, ModelProvider provider) {
        ModelType type = endpoint.getModelType();
        if (type == null) {
            throw new PlatformException(
                    "model_type_required",
                    "ChatModel type is required to build an instance for " + endpoint.getModelName(),
                    null);
        }
        log.debug(
                "Building model instance: provider={}, model={}, type={}",
                endpoint.getProviderName(),
                endpoint.getModelName(),
                type);
        return switch (type) {
            case LLM -> assemble(provider.createChatModel(endpoint), raw -> {
                var managed = decorate(raw, endpoint, decorators);
                var direct = decorate(managed, endpoint, directObservations);
                return ModelInstance.managedChat(endpoint.getId(), endpoint, raw, managed, direct);
            });
            case TEXT_EMBEDDING -> assemble(
                    provider.createEmbeddingModel(endpoint),
                    raw -> ModelInstance.forEmbedding(
                            endpoint.getId(), endpoint, raw, decorateEmbedding(raw, endpoint)));
            default -> throw new PlatformException(
                    "unsupported_model_type", "ChatModel type " + type + " is not yet supported by the runtime", null);
        };
    }

    /** 装饰失败时实例尚未进入缓存，由工厂回收原始连接，同时保留初始异常。 */
    private static <T> ModelInstance assemble(T raw, Function<T, ModelInstance> builder) {
        Objects.requireNonNull(raw, "供应商未返回模型");
        try {
            return builder.apply(raw);
        } catch (RuntimeException | Error failure) {
            if (raw instanceof AutoCloseable resource) {
                try {
                    resource.close();
                } catch (Exception closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            }
            throw failure;
        }
    }

    private static ChatModel decorate(ChatModel model, ModelEndpoint endpoint, List<ChatModelDecorator> chain) {
        for (var decorator : chain) model = Objects.requireNonNull(decorator.decorate(model, endpoint), "聊天模型装饰器返回空值");
        return model;
    }

    private io.aigoodle.ai.embedding.EmbeddingModel decorateEmbedding(
            io.aigoodle.ai.embedding.EmbeddingModel model, ModelEndpoint endpoint) {
        for (var decorator : embeddingDecorators)
            model = Objects.requireNonNull(decorator.decorate(model, endpoint), "向量模型装饰器返回空值");
        return model;
    }

    public void evict(String tenantId, String endpointId) {
        if (endpointId == null) return;
        String normalizedTenant = normalizeTenant(tenantId);
        cache.forEach((key, value) -> {
            if (key.tenantId().equals(normalizedTenant)
                    && key.endpointId().equals(endpointId)
                    && cache.remove(key, value)) closeQuietly(value);
        });
    }

    /**
     * Compatibility and deployment-maintenance operation. Business services should use
     * {@link #evict(String, String)} so one tenant cannot invalidate another tenant's runtime.
     */
    @Deprecated(forRemoval = false)
    public void evict(String endpointId) {
        evictAllTenants(endpointId);
    }

    public void evictAllTenants(String endpointId) {
        if (endpointId == null) return;
        cache.forEach((key, value) -> {
            if (key.endpointId().equals(endpointId) && cache.remove(key, value)) closeQuietly(value);
        });
    }

    public void clear() {
        cache.forEach((key, value) -> {
            if (cache.remove(key, value)) closeQuietly(value);
        });
    }

    public void close() {
        clear();
    }

    private static void closeQuietly(ModelInstance value) {
        try {
            value.close();
        } catch (RuntimeException failure) {
            log.warn("Failed to close model {}", value.getId(), failure);
        }
    }

    private static String normalizeTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default" : tenantId.trim();
    }
}
