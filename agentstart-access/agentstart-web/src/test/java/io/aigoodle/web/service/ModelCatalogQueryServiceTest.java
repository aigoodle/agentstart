package io.aigoodle.web.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.entity.PredefinedModelEntity;
import io.aigoodle.model.entity.ProviderCredentialEntity;
import io.aigoodle.model.entity.ProviderDefinitionEntity;
import io.aigoodle.model.entity.ProviderModelSettingEntity;
import io.aigoodle.model.enums.ModelFeature;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelParameterRule;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.model.service.ProviderCredentialService;
import io.aigoodle.model.service.ProviderDefinitionService;
import io.aigoodle.model.service.ProviderModelSettingsService;
import io.aigoodle.web.dto.model.CatalogModelView;
import io.aigoodle.web.dto.model.GroupedModelView;
import io.aigoodle.web.dto.model.GroupedProviderView;
import io.aigoodle.web.dto.model.ModelParametersView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ModelCatalogQueryServiceTest {

    @Test
    void visionBucketExcludesGenerationModelsAndKeepsActualLlmType() {
        var models = mock(ModelService.class);
        var credentials = mock(ProviderCredentialService.class);
        var definitions = mock(ProviderDefinitionService.class);
        var settings = mock(ProviderModelSettingsService.class);
        var provider = new ProviderDefinitionEntity();
        provider.setName("openai");
        when(definitions.list("t1")).thenReturn(List.of(provider));
        when(credentials.findPrimary("t1", "openai")).thenReturn(new ProviderCredentialEntity());
        var vision = predefined("openai", "vision", ModelType.LLM);
        vision.setFeatures("[\"VISION\"]");
        var disabled = predefined("openai", "disabled", ModelType.LLM);
        disabled.setFeatures("[\"VISION\"]");
        when(definitions.deserializeFeatures("[\"VISION\"]")).thenReturn(Set.of(ModelFeature.VISION));
        when(definitions.listPredefined("t1", "openai"))
                .thenReturn(List.of(
                        vision,
                        disabled,
                        predefined("openai", "text", ModelType.LLM),
                        predefined("openai", "image", ModelType.IMAGE),
                        predefined("openai", "video", ModelType.VIDEO)));
        var enabled = new ProviderModelSettingEntity();
        enabled.setEnabled(true);
        when(settings.settingIndex("t1", "openai"))
                .thenReturn(Map.of(
                        "vision::LLM",
                        enabled,
                        "text::LLM",
                        enabled,
                        "image::IMAGE",
                        enabled,
                        "video::VIDEO",
                        enabled));
        when(models.listByProvider("t1", "openai"))
                .thenReturn(List.of(agentModel("openai", "disabled", ModelType.LLM, true)));
        var queries = new ModelCatalogQueryService(
                models, new ModelProviderRegistry(List.of()), credentials, definitions, settings);
        var grouped = queries.groupedModelsByType("t1");
        assertThat(grouped.get("VISION")).hasSize(1);
        assertThat(grouped.get("VISION").get(0).getModelList())
                .extracting(GroupedModelView::getModelName)
                .containsExactly("vision");
        assertThat(grouped.get("VISION").get(0).getModelList().get(0).getId()).isEqualTo("openai::vision::LLM");
        assertThat(grouped.get("LLM").get(0).getModelList()).hasSize(2);
        assertThat(grouped.get("VIDEO").get(0).getModelList())
                .extracting(GroupedModelView::getModelName)
                .containsExactly("video");
        assertThat(grouped.get("IMAGE").get(0).getModelList())
                .extracting(GroupedModelView::getModelName)
                .containsExactly("image");
    }

    @Test
    void oldQwenVlCatalogGetsVisionLabelsAndIsSelectableWithoutRefetchingOrDatabaseWrites() {
        var models = mock(ModelService.class);
        var definitions = mock(ProviderDefinitionService.class);
        var credentials = mock(ProviderCredentialService.class);
        var settings = mock(ProviderModelSettingsService.class);
        var provider = new ProviderDefinitionEntity();
        provider.setName("qwen");
        var old = predefined("qwen", "qwen-vl-max", ModelType.LLM);
        old.setFeatures("[]");
        when(definitions.list("t1")).thenReturn(List.of(provider));
        when(definitions.listPredefined("t1", "qwen")).thenReturn(List.of(old));
        when(credentials.findPrimary("t1", "qwen")).thenReturn(new ProviderCredentialEntity());
        var enabled = new ProviderModelSettingEntity();
        enabled.setEnabled(true);
        when(settings.settingIndex("t1", "qwen")).thenReturn(Map.of("qwen-vl-max::LLM", enabled));
        when(settings.listDefaults("t1")).thenReturn(Map.of());
        when(models.listByProvider("t1", "qwen"))
                .thenReturn(List.of(agentModel("qwen", "qwen-vl-plus", ModelType.LLM, true)));
        var queries = new ModelCatalogQueryService(
                models, new ModelProviderRegistry(List.of()), credentials, definitions, settings);
        assertThat(queries.catalog("qwen", "t1")).allSatisfy(row -> {
            assertThat(row.getModelType()).isEqualTo(ModelType.LLM);
            assertThat(row.getFeatures()).contains(ModelFeature.VISION);
        });
        assertThat(queries.groupedModelsByType("t1").get("VISION").get(0).getModelList())
                .extracting(GroupedModelView::getModelName)
                .containsExactly("qwen-vl-max", "qwen-vl-plus");
        assertThat(old.getFeatures()).isEqualTo("[]");
        org.mockito.Mockito.verify(definitions, org.mockito.Mockito.never())
                .upsertPredefined(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void catalogRetainsLegacyVideoDefaultsAfterSeparatingTheVisualSlots() {
        var models = mock(ModelService.class);
        var definitions = mock(ProviderDefinitionService.class);
        var settings = mock(ProviderModelSettingsService.class);
        var selected = new io.aigoodle.model.entity.TenantDefaultModelEntity();
        selected.setProviderName("qwen");
        selected.setModelName("wan2.6-t2v");
        selected.setModelType(io.aigoodle.model.enums.DefaultModelType.VISION_VIDEO);
        when(settings.listDefaults("t1"))
                .thenReturn(Map.of(io.aigoodle.model.enums.DefaultModelType.VISION_VIDEO, selected));
        when(settings.settingIndex("t1", "qwen")).thenReturn(Map.of());
        when(definitions.listPredefined("t1", "qwen"))
                .thenReturn(List.of(predefined("qwen", "wan2.6-t2v", ModelType.VIDEO)));
        when(models.listByProvider("t1", "qwen")).thenReturn(List.of());
        var queries = new ModelCatalogQueryService(
                models,
                new ModelProviderRegistry(List.of()),
                mock(ProviderCredentialService.class),
                definitions,
                settings);
        assertThat(queries.catalog("qwen", "t1").get(0).getIsDefault()).isTrue();
    }

    @Test
    void partialPersistedCatalogIncludesNewPresetsAndReadsTenantStateOnce() {
        ModelService models = mock(ModelService.class);
        ProviderCredentialService credentials = mock(ProviderCredentialService.class);
        ProviderModelSettingsService settings = mock(ProviderModelSettingsService.class);
        ProviderDefinitionService definitions = mock(ProviderDefinitionService.class);
        var existing = new ProviderDefinitionEntity();
        existing.setName("openai");
        existing.setLabel("OpenAI");
        when(definitions.list("tenant-a")).thenReturn(List.of(existing));
        var registry = new ModelProviderRegistry(List.of(
                io.aigoodle.model.provider.builtin.BuiltinModelProviders.openai(),
                io.aigoodle.model.provider.builtin.BuiltinModelProviders.custom()));
        var queries = new ModelCatalogQueryService(models, registry, credentials, definitions, settings);
        assertThat(queries.providers("tenant-a"))
                .extracting(io.aigoodle.web.dto.ProviderView::getName)
                .containsExactly("openai", "openai-compatible");
        org.mockito.Mockito.verify(models).list("tenant-a");
        org.mockito.Mockito.verify(credentials).listForTenant("tenant-a");
        org.mockito.Mockito.verify(settings).listForTenant("tenant-a");
        org.mockito.Mockito.verify(credentials, org.mockito.Mockito.never())
                .findPrimary(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verify(settings, org.mockito.Mockito.never())
                .settingIndex(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void exposesOnlyPropertiesDeclaredByParameterRules() {
        ModelService modelService = mock(ModelService.class);
        ModelParameterRule temperature = ModelParameterRule.builder()
                .name("temperature")
                .label("Temperature")
                .type(ModelParameterRule.Type.FLOAT)
                .build();
        when(modelService.parameterRulesFor("tenant-a", "model-1")).thenReturn(List.of(temperature));
        when(modelService.getModelProperties("tenant-a", "model-1"))
                .thenReturn(Map.of("temperature", 0.7, "apiKey", "must-not-leak"));
        ModelCatalogQueryService queryService = new ModelCatalogQueryService(
                modelService,
                new ModelProviderRegistry(List.of()),
                mock(ProviderCredentialService.class),
                mock(ProviderDefinitionService.class),
                mock(ProviderModelSettingsService.class));

        ModelParametersView parameterView = queryService.parameters("tenant-a", "model-1");

        assertThat(parameterView.getParameters()).isEqualTo(Map.of("temperature", 0.7));
    }

    /**
     * The "系统默认模型" dropdown must list only switched-on models and never the
     * same model twice — a materialized {@code agent_model} copy of a predefined
     * model (created by ModelService#findOrMaterialize on default resolution)
     * used to surface as a duplicate option.
     */
    @Test
    void groupedModelsByTypeListsOnlyEnabledModelsAndDedupesMaterializedRows() {
        ModelService modelService = mock(ModelService.class);
        ProviderCredentialService credentialService = mock(ProviderCredentialService.class);
        ProviderDefinitionService definitionService = mock(ProviderDefinitionService.class);
        ProviderModelSettingsService settingsService = mock(ProviderModelSettingsService.class);

        ProviderDefinitionEntity openai = new ProviderDefinitionEntity();
        openai.setName("openai");
        openai.setLabel("OpenAI");

        when(definitionService.list("t1")).thenReturn(List.of(openai));
        when(credentialService.findPrimary("t1", "openai")).thenReturn(new ProviderCredentialEntity());

        // Switch state: gpt-4o ON; gpt-4o-mini has no setting row (= disabled).
        ProviderModelSettingEntity enabledSetting = new ProviderModelSettingEntity();
        enabledSetting.setEnabled(Boolean.TRUE);
        when(settingsService.settingIndex("t1", "openai")).thenReturn(Map.of("gpt-4o::LLM", enabledSetting));

        when(definitionService.listPredefined("t1", "openai"))
                .thenReturn(List.of(
                        predefined("openai", "gpt-4o", ModelType.LLM),
                        predefined("openai", "gpt-4o-mini", ModelType.LLM)));

        // Materialized copy of gpt-4o (enabled=true) must NOT re-add the model;
        // the switched-off custom row must stay hidden.
        when(modelService.listByProvider("t1", "openai"))
                .thenReturn(List.of(
                        agentModel("openai", "gpt-4o", ModelType.LLM, true),
                        agentModel("openai", "my-custom-llm", ModelType.LLM, true),
                        agentModel("openai", "switched-off", ModelType.LLM, false)));

        ModelCatalogQueryService queryService = new ModelCatalogQueryService(
                modelService,
                new ModelProviderRegistry(List.of()),
                credentialService,
                definitionService,
                settingsService);

        Map<String, List<GroupedProviderView>> grouped = queryService.groupedModelsByType("t1");

        List<GroupedProviderView> llmProviders = grouped.get("LLM");
        assertThat(llmProviders).hasSize(1);
        List<GroupedModelView> modelList = llmProviders.get(0).getModelList();
        assertThat(modelList).extracting(GroupedModelView::getModelName).containsExactly("gpt-4o", "my-custom-llm");
        // Types without candidates keep their empty buckets.
        assertThat(grouped.get("TEXT_EMBEDDING")).isEmpty();
    }

    /** Providers without a saved credential offer no candidates at all. */
    @Test
    void groupedModelsByTypeSkipsProvidersWithoutCredential() {
        ModelService modelService = mock(ModelService.class);
        ProviderCredentialService credentialService = mock(ProviderCredentialService.class);
        ProviderDefinitionService definitionService = mock(ProviderDefinitionService.class);
        ProviderModelSettingsService settingsService = mock(ProviderModelSettingsService.class);

        ProviderDefinitionEntity openai = new ProviderDefinitionEntity();
        openai.setName("openai");
        when(definitionService.list("t1")).thenReturn(List.of(openai));
        when(credentialService.findPrimary("t1", "openai")).thenReturn(null);

        ModelCatalogQueryService queryService = new ModelCatalogQueryService(
                modelService,
                new ModelProviderRegistry(List.of()),
                credentialService,
                definitionService,
                settingsService);

        Map<String, List<GroupedProviderView>> grouped = queryService.groupedModelsByType("t1");

        assertThat(grouped.values()).allSatisfy(List::isEmpty);
    }

    /**
     * The catalog popover must show one row per model: a materialized
     * {@code agent_model} copy of a predefined model is dropped so users don't
     * see two entries (with two conflicting switches) for the same model.
     */
    @Test
    void catalogHidesMaterializedCopiesOfPredefinedModels() {
        ModelService modelService = mock(ModelService.class);
        ProviderDefinitionService definitionService = mock(ProviderDefinitionService.class);
        ProviderModelSettingsService settingsService = mock(ProviderModelSettingsService.class);

        ProviderModelSettingEntity enabledSetting = new ProviderModelSettingEntity();
        enabledSetting.setEnabled(Boolean.TRUE);
        when(settingsService.settingIndex("t1", "openai")).thenReturn(Map.of("gpt-4o::LLM", enabledSetting));
        when(settingsService.listDefaults("t1")).thenReturn(Map.of());

        when(definitionService.listPredefined("t1", "openai"))
                .thenReturn(List.of(predefined("openai", "gpt-4o", ModelType.LLM)));
        when(modelService.listByProvider("t1", "openai"))
                .thenReturn(List.of(
                        agentModel("openai", "gpt-4o", ModelType.LLM, true),
                        agentModel("openai", "my-custom-llm", ModelType.LLM, true)));

        ModelCatalogQueryService queryService = new ModelCatalogQueryService(
                modelService,
                new ModelProviderRegistry(List.of()),
                mock(ProviderCredentialService.class),
                definitionService,
                settingsService);

        List<CatalogModelView> catalog = queryService.catalog("openai", "t1");

        assertThat(catalog).extracting(CatalogModelView::getModel).containsExactly("gpt-4o", "my-custom-llm");
        assertThat(catalog.get(0).getSource()).isEqualTo("predefined");
        assertThat(catalog.get(0).getEnabled()).isTrue();
        assertThat(catalog.get(1).getSource()).isEqualTo("custom");
    }

    private static PredefinedModelEntity predefined(String providerName, String model, ModelType modelType) {
        PredefinedModelEntity entity = new PredefinedModelEntity();
        entity.setProviderName(providerName);
        entity.setModel(model);
        entity.setLabel(model);
        entity.setModelType(modelType);
        return entity;
    }

    private static ModelEntity agentModel(String providerName, String modelName, ModelType modelType, boolean enabled) {
        ModelEntity entity = new ModelEntity();
        entity.setProviderName(providerName);
        entity.setModelName(modelName);
        entity.setModelType(modelType);
        entity.setEnabled(enabled);
        return entity;
    }
}
