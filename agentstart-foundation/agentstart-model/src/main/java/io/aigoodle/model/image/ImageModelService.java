package io.aigoodle.model.image;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.service.*;
import java.util.Map;

/** Uses the same tenant credentials and enable switches as the model management UI. */
public final class ImageModelService {
    private final ModelService models;
    private final ModelProviderRegistry providers;
    private final ProviderDefinitionService definitions;
    private final ProviderModelSettingsService settings;

    public ImageModelService(
            ModelService models,
            ModelProviderRegistry providers,
            ProviderDefinitionService definitions,
            ProviderModelSettingsService settings) {
        this.models = models;
        this.providers = providers;
        this.definitions = definitions;
        this.settings = settings;
    }

    private java.util.List<io.aigoodle.model.runtime.ImageModelDecorator> decorators = java.util.List.of();

    public void setDecorators(java.util.List<io.aigoodle.model.runtime.ImageModelDecorator> decorators) {
        this.decorators = java.util.List.copyOf(decorators);
    }

    public ModelEndpoint resolve(String tenantId, Map<String, Object> selection) {
        String id = text(selection.get("modelId"));
        io.aigoodle.model.entity.ModelEntity entity;
        if (id != null) entity = models.require(tenantId, id);
        else {
            String provider = text(selection.get("providerName")), name = text(selection.get("modelName"));
            if (provider == null || name == null) throw new IllegalArgumentException("Select a configured image model");
            if (selection.get("modelType") != null
                    && !"IMAGE".equalsIgnoreCase(String.valueOf(selection.get("modelType"))))
                throw new IllegalArgumentException("生图节点仅支持图片类型（IMAGE）的模型，请重新选择图片模型");
            ModelType selectedType = ModelType.IMAGE;
            var predefined = definitions.findPredefined(tenantId, provider, name, selectedType);
            if (predefined != null && !settings.isEnabled(tenantId, provider, name, selectedType))
                throw new IllegalArgumentException("Image model is disabled");
            // Only catalogue entries or already registered custom models may be selected.
            if (predefined == null) {
                entity = models.listByProvider(tenantId, provider).stream()
                        .filter(value -> value.getModelType() == selectedType && name.equals(value.getModelName()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Image model is not registered"));
            } else entity = models.findOrMaterialize(tenantId, provider, name, selectedType);
        }
        requireImageType(entity.getModelType());
        if (!Boolean.TRUE.equals(entity.getEnabled()))
            throw new IllegalArgumentException("Select an enabled image model");
        var definition = definitions.findByName(tenantId, entity.getProviderName());
        if (definition != null && Boolean.FALSE.equals(definition.getEnabled()))
            throw new IllegalArgumentException("Image provider is disabled");
        if (definitions.findPredefined(tenantId, entity.getProviderName(), entity.getModelName(), entity.getModelType())
                        != null
                && !settings.isEnabled(
                        tenantId, entity.getProviderName(), entity.getModelName(), entity.getModelType()))
            throw new IllegalArgumentException("Image model is disabled");
        return models.resolveEndpoint(entity);
    }

    public ImageModel create(ModelEndpoint endpoint) {
        requireImageType(endpoint.getModelType());
        var definition = definitions.findByName(endpoint.getTenantId(), endpoint.getProviderName());
        var provider = definition == null || text(definition.getImplementationKey()) == null
                ? providers.get(endpoint.getProviderName())
                : providers.getByImplementationKey(definition.getImplementationKey());
        if (provider == null)
            throw new IllegalArgumentException("图片模型供应商「" + endpoint.getProviderName() + "」的实现未安装，请检查供应商配置");
        try {
            ImageModel model = provider.createImageModel(endpoint);
            for (var decorator : decorators) model = decorator.decorate(model, endpoint);
            return model;
        } catch (UnsupportedOperationException unsupported) {
            throw new IllegalArgumentException(
                    "图片模型「" + endpoint.getModelName() + "」（供应商「" + endpoint.getProviderName()
                            + "」）不支持当前生图接口，请检查供应商和模型配置",
                    unsupported);
        }
    }

    private static void requireImageType(ModelType type) {
        if (type != ModelType.IMAGE) throw new IllegalArgumentException("生图节点仅支持图片类型（IMAGE）的模型，请重新选择图片模型");
    }

    private static String text(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }
}
