package io.aigoodle.model.provider.builtin;

import io.aigoodle.model.enums.ModelFeature;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.provider.PredefinedModel;
import io.aigoodle.model.registry.ModelCapabilityRule;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 普通供应商只提供数据，协议交给模型后端，密钥始终取自租户端点。 */
public record ProviderSpec(
        String name, String label, URI baseUrl, String protocol, Set<ModelType> types, List<Model> models) {
    public record Model(
            String id, ModelType type, Integer contextLength, Integer dimensions, Set<ModelFeature> features) {
        private PredefinedModel build(String provider) {
            if (id == null || id.isBlank() || !id.equals(id.strip()) || type == null)
                throw new IllegalArgumentException("模型 ID 和类型不能为空");
            var capabilities = features == null ? Set.<ModelFeature>of() : Set.copyOf(features);
            if (type == ModelType.TEXT_EMBEDDING) {
                if (dimensions == null || dimensions <= 0 || contextLength != null || !capabilities.isEmpty())
                    throw new IllegalArgumentException("向量模型需要正整数维度，不能配置聊天参数：" + id);
            } else if (dimensions != null || (contextLength != null && contextLength <= 0)) {
                throw new IllegalArgumentException("聊天模型上下文或维度配置错误：" + id);
            }
            capabilities = new ModelCapabilityRule(provider, id, capabilities).features();
            return PredefinedModel.builder()
                    .model(id)
                    .label(id)
                    .modelType(type)
                    .contextLength(contextLength)
                    .dimensions(dimensions)
                    .features(capabilities)
                    .build();
        }
    }

    public ModelProvider provider() {
        if (name == null
                || !name.matches("[a-z][a-z0-9_-]{0,62}")
                || (protocol != null && !protocol.matches("[a-z][a-z0-9_-]{0,62}")))
            throw new IllegalArgumentException("无效的供应商或协议标识：" + name);
        if (baseUrl == null
                || baseUrl.getHost() == null
                || baseUrl.getUserInfo() != null
                || baseUrl.getQuery() != null
                || baseUrl.getFragment() != null
                || !Set.of("http", "https").contains(baseUrl.getScheme()))
            throw new IllegalArgumentException("请配置不含凭证的供应商地址：" + name);
        var supported = types == null ? Set.of(ModelType.LLM) : Set.copyOf(types);
        if (supported.isEmpty()
                || !Set.of(ModelType.LLM, ModelType.TEXT_EMBEDDING).containsAll(supported))
            throw new IllegalArgumentException("声明式供应商仅支持聊天和向量：" + name);
        var ids = new HashSet<String>();
        var catalog = models == null
                ? List.<PredefinedModel>of()
                : models.stream()
                        .map(model -> {
                            if (model.type() == null || !supported.contains(model.type()) || !ids.add(model.id()))
                                throw new IllegalArgumentException("模型重复或类型未声明：" + model.id());
                            return model.build(name);
                        })
                        .toList();
        var features = catalog.stream()
                .filter(model -> model.getModelType() == ModelType.LLM)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        PredefinedModel::getModel, PredefinedModel::getFeatures));
        return new OpenAiCompatibleModelProvider(
                name,
                label == null ? name : label,
                baseUrl.toString(),
                catalog,
                true,
                supported,
                protocol == null ? "openai" : protocol) {
            @Override
            public java.util.Optional<Set<ModelFeature>> featureOverride(String model) {
                return java.util.Optional.ofNullable(features.get(model));
            }
        };
    }
}
