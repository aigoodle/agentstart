package io.aigoodle.model.video;

import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.entity.ProviderModelSettingEntity;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.service.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Uses the same tenant credentials and enable switches as the model management UI. */
public final class VideoModelService {
    private static final String PRESET = "preset-";
    private final ModelService models;
    private final ModelProviderRegistry providers;
    private final ProviderDefinitionService definitions;
    private final ProviderModelSettingsService settings;

    public VideoModelService(
            ModelService models,
            ModelProviderRegistry providers,
            ProviderDefinitionService definitions,
            ProviderModelSettingsService settings) {
        this.models = models;
        this.providers = providers;
        this.definitions = definitions;
        this.settings = settings;
    }

    public ModelEndpoint resolve(String tenantId, Map<String, Object> selection) {
        String id = text(selection.get("modelId"));
        ModelEntity entity;
        if (id != null && id.startsWith(PRESET)) {
            var setting = settings.listForTenant(tenantId).stream()
                    .filter(row -> selectable(row) && id.equals(PRESET + row.getId()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("该视频模型已停用或不可用，请重新选择"));
            if (definitions.findPredefined(tenantId, setting.getProviderName(), setting.getModelName(), ModelType.VIDEO) == null)
                throw new IllegalArgumentException("视频模型已移出目录，请重新选择");
            entity = preview(tenantId, setting);
        } else if (id != null) entity = models.require(tenantId, id);
        else {
            if (selection.get("modelType") != null
                    && !"VIDEO".equalsIgnoreCase(String.valueOf(selection.get("modelType"))))
                throw new IllegalArgumentException("视频生成仅支持 VIDEO 类型模型");
            String provider = text(selection.get("providerName")), name = text(selection.get("modelName"));
            if (provider == null || name == null) throw new IllegalArgumentException("Select a configured video model");
            if (!providers.get(provider).supports(ModelType.VIDEO))
                throw new IllegalArgumentException("Provider has no video capability");
            var predefined = definitions.findPredefined(tenantId, provider, name, ModelType.VIDEO);
            if (predefined != null && !settings.isEnabled(tenantId, provider, name, ModelType.VIDEO))
                throw new IllegalArgumentException("Video model is disabled");
            // Only catalogue entries or already registered custom models may be selected.
            if (predefined == null) {
                entity = models.listByProvider(tenantId, provider).stream()
                        .filter(value -> value.getModelType() == ModelType.VIDEO && name.equals(value.getModelName()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Video model is not registered"));
            } else entity = models.findOrMaterialize(tenantId, provider, name, ModelType.VIDEO);
        }
        return enabledEndpoint(tenantId, entity, ModelType.VIDEO);
    }

    public VideoNarrator narrator(String tenantId, String modelId) {
        if (text(modelId) == null) throw new IllegalArgumentException("请选择已配置的配音模型");
        var endpoint = enabledEndpoint(tenantId, models.require(tenantId, modelId), ModelType.TTS);
        return providers.get(endpoint.getProviderName()).createVideoNarrator(endpoint);
    }

    private ModelEndpoint enabledEndpoint(
            String tenantId, ModelEntity entity, ModelType type) {
        String kind = type == ModelType.TTS ? "TTS" : "video";
        if (entity.getModelType() != type || !Boolean.TRUE.equals(entity.getEnabled()))
            throw new IllegalArgumentException("Select an enabled " + kind + " model");
        var definition = definitions.findByName(tenantId, entity.getProviderName());
        if (definition != null && Boolean.FALSE.equals(definition.getEnabled()))
            throw new IllegalArgumentException(kind + " provider is disabled");
        if (definitions.findPredefined(tenantId, entity.getProviderName(), entity.getModelName(), type) != null
                && !settings.isEnabled(tenantId, entity.getProviderName(), entity.getModelName(), type))
            throw new IllegalArgumentException(kind + " model is disabled");
        return models.resolveEndpoint(entity);
    }

    public VideoModel create(ModelEndpoint endpoint) {
        if (endpoint.getModelType() != ModelType.VIDEO) throw new IllegalArgumentException("Not a video model");
        return providers.get(endpoint.getProviderName()).createVideoModel(endpoint);
    }

    public Map<String, Object> capabilities(String tenantId, Map<String, Object> selection) {
        var endpoint = resolve(tenantId, selection);
        var video = create(endpoint);
        return Map.of(
                "modelId",
                endpoint.getId(),
                "providerName",
                endpoint.getProviderName(),
                "modelName",
                endpoint.getModelName(),
                "parameterSchema",
                video.parameterSchema(),
                "operations",
                video.operations(),
                "digitalHuman",
                video.digitalHuman());
    }

    public record Choice(String id, String name, String provider, DigitalHumanCapabilities capabilities) {}

    private boolean selectable(ProviderModelSettingEntity setting) {
        return setting.getModelType() == ModelType.VIDEO && Boolean.TRUE.equals(setting.getEnabled())
                && setting.getId() != null;
    }

    private ModelEntity preview(String tenantId, ProviderModelSettingEntity setting) {
        String provider = setting.getProviderName(), name = setting.getModelName();
        var entity = models.findOrPreview(tenantId, provider, name, ModelType.VIDEO);
        if (entity.getId() == null) entity.setId(PRESET + setting.getId());
        return entity;
    }

    public List<Choice> digitalHumanModels(String tenantId) {
        record Key(String provider, String name) {}
        var candidates = new LinkedHashMap<Key, ModelEntity>();
        for (var entity : models.listByType(tenantId, ModelType.VIDEO))
            candidates.putIfAbsent(new Key(entity.getProviderName(), entity.getModelName()), entity);
        // Enabling a built-in model creates a tenant setting before its first runtime invocation.
        for (var setting : settings.listForTenant(tenantId)) {
            if (!selectable(setting)) continue;
            var key = new Key(setting.getProviderName(), setting.getModelName());
            if (candidates.containsKey(key)) continue;
            if (definitions.findPredefined(tenantId, key.provider(), key.name(), ModelType.VIDEO) != null)
                candidates.put(key, preview(tenantId, setting));
        }
        var choices = new ArrayList<Choice>();
        for (var entity : candidates.values()) {
            try {
                var endpoint = enabledEndpoint(tenantId, entity, ModelType.VIDEO);
                var capabilities = create(endpoint).digitalHuman();
                if (capabilities.nativeSpeech() || capabilities.fixedVoice())
                    choices.add(new Choice(endpoint.getId(), endpoint.getModelName(),
                            endpoint.getProviderName(), capabilities));
            } catch (IllegalArgumentException | UnsupportedOperationException | io.aigoodle.common.exception.PlatformException unavailable) {
                continue;
            }
        }
        return List.copyOf(choices);
    }

    private static String text(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }
}
