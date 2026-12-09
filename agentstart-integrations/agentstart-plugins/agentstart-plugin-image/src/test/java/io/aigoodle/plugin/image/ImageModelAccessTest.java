package io.aigoodle.plugin.image;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.model.entity.*;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.image.ImageModelService;
import io.aigoodle.model.provider.*;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.service.*;
import java.util.Map;
import org.junit.jupiter.api.*;

class ImageModelAccessTest {
    ModelService models = mock(ModelService.class);
    ProviderDefinitionService definitions = mock(ProviderDefinitionService.class);
    ProviderModelSettingsService settings = mock(ProviderModelSettingsService.class);
    ModelProviderRegistry providers = mock(ModelProviderRegistry.class);
    ImageModelService service = new ImageModelService(models, providers, definitions, settings);
    ModelEntity entity;

    @BeforeEach
    void setup() {
        entity = new ModelEntity();
        entity.setProviderName("volcengine");
        entity.setModelName("seedream");
        entity.setModelType(ModelType.IMAGE);
        entity.setEnabled(true);
        when(models.require("tenant-a", "image-id")).thenReturn(entity);
    }

    @Test
    void resolvesModelIdInTrustedTenantAndNeverUsesClientCredentials() {
        var endpoint = ModelEndpoint.builder()
                .apiKey("host-key")
                .modelType(ModelType.IMAGE)
                .build();
        when(models.resolveEndpoint(entity)).thenReturn(endpoint);
        assertThat(service.resolve("tenant-a", Map.of("modelId", "image-id", "apiKey", "client-key")))
                .isSameAs(endpoint);
        verify(models).require("tenant-a", "image-id");
    }

    @Test
    void rejectsDisabledAndWrongTypeModels() {
        entity.setEnabled(false);
        assertThatThrownBy(() -> service.resolve("tenant-a", Map.of("modelId", "image-id")))
                .isInstanceOf(IllegalArgumentException.class);
        entity.setEnabled(true);
        entity.setModelType(ModelType.TEXT_EMBEDDING);
        assertThatThrownBy(() -> service.resolve("tenant-a", Map.of("modelId", "image-id")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(models, never()).resolveEndpoint(any(ModelEntity.class));
    }

    @Test
    void rejectsLegacyVisualAndVideoSelectionsByNameIdAndEndpoint() {
        for (var type : java.util.List.of(ModelType.LLM, ModelType.VIDEO)) {
            entity.setModelType(type);
            // A forged IMAGE label cannot change the persisted model's real type.
            assertThatThrownBy(() -> service.resolve("tenant-a", Map.of("modelId", "image-id", "modelType", "IMAGE")))
                    .hasMessageContaining("仅支持图片类型");
            assertThatThrownBy(() -> service.resolve(
                            "tenant-a",
                            Map.of("providerName", "volcengine", "modelName", "seedream", "modelType", type.name())))
                    .hasMessageContaining("仅支持图片类型");
            assertThatThrownBy(() -> service.create(
                            ModelEndpoint.builder().modelType(type).build()))
                    .hasMessageContaining("仅支持图片类型");
        }
        assertThatThrownBy(() -> service.resolve(
                        "tenant-a", Map.of("providerName", "qwen", "modelName", "visual", "modelType", "VISION")))
                .hasMessageContaining("仅支持图片类型");
        verify(models, never()).resolveEndpoint(any(ModelEntity.class));
        verifyNoInteractions(providers);
    }

    @Test
    void unsupportedProviderGenerationCapabilityHasAClearError() {
        var provider = mock(ModelProvider.class);
        var endpoint = ModelEndpoint.builder()
                .modelType(ModelType.IMAGE)
                .providerName("image-only")
                .build();
        when(providers.get("image-only")).thenReturn(provider);
        when(provider.createImageModel(endpoint)).thenThrow(new UnsupportedOperationException());
        assertThatThrownBy(() -> service.create(endpoint))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("生图接口");
    }

    @Test
    void rejectsDisabledCatalogueModelEvenWhenMaterializedRowIsEnabled() {
        when(definitions.findPredefined("tenant-a", "volcengine", "seedream", ModelType.IMAGE))
                .thenReturn(new PredefinedModelEntity());
        assertThatThrownBy(() -> service.resolve("tenant-a", Map.of("modelId", "image-id")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(models, never()).resolveEndpoint(any(ModelEntity.class));
    }
}
