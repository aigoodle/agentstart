package io.aigoodle.plugin.video;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.entity.PredefinedModelEntity;
import io.aigoodle.model.entity.ProviderModelSettingEntity;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.qwen.QwenModelProvider;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.service.*;
import io.aigoodle.model.video.VideoModelService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;

class VideoNarratorAccessTest {
    ModelService models = mock(ModelService.class);
    ProviderDefinitionService definitions = mock(ProviderDefinitionService.class);
    ProviderModelSettingsService settings = mock(ProviderModelSettingsService.class);
    ModelProviderRegistry providers = new ModelProviderRegistry(List.of(new QwenModelProvider()));
    VideoModelService service = new VideoModelService(models, providers, definitions, settings);
    ModelEntity entity = new ModelEntity();

    @BeforeEach
    void setup() {
        entity.setProviderName("qwen");
        entity.setModelName("qwen3-tts-flash");
        entity.setModelType(ModelType.TTS);
        entity.setEnabled(true);
        when(models.require("tenant-a", "tts-id")).thenReturn(entity);
        when(models.require("tenant-b", "tts-id")).thenThrow(new IllegalArgumentException("missing"));
    }

    private ModelEntity video(String id, String name) {
        var model = new ModelEntity();
        model.setId(id);
        model.setModelName(name);
        model.setProviderName("qwen");
        model.setEnabled(true);
        model.setModelType(ModelType.VIDEO);
        return model;
    }

    @Test
    void offersNewlyEnabledPresetsOnceAndRechecksTenantAndSwitchBeforeSubmission() {
        String tenant = "tenant-a", name = "wan2.6-i2v";
        var setting = new ProviderModelSettingEntity();
        setting.setModelType(ModelType.VIDEO);
        setting.setProviderName("qwen");
        setting.setModelName(name);
        setting.setId("123");
        setting.setEnabled(true);
        when(settings.listForTenant(tenant)).thenReturn(List.of(setting));
        when(definitions.findPredefined(tenant, "qwen", name, ModelType.VIDEO)).thenReturn(new PredefinedModelEntity());
        when(settings.isEnabled(tenant, "qwen", name, ModelType.VIDEO)).thenReturn(true);
        when(models.findOrPreview(tenant, "qwen", name, ModelType.VIDEO)).thenAnswer(i -> video(null, name));
        when(models.resolveEndpoint(any(ModelEntity.class))).thenAnswer(i -> {
            ModelEntity value = i.getArgument(0);
            return ModelEndpoint.builder().providerName("qwen").modelType(ModelType.VIDEO)
                    .id(value.getId()).modelName(value.getModelName()).apiKey("configured-key").build();
        });
        var textOnly = video("text", "wan2.6-t2v");
        when(models.listByType(tenant, ModelType.VIDEO)).thenReturn(List.of(textOnly));
        var catalog = service.digitalHumanModels(tenant);
        assertEquals(1, catalog.size());
        assertTrue(catalog.getFirst().capabilities().fixedVoice());
        var selection = Map.<String, Object>of("modelId", catalog.getFirst().id());
        assertEquals(name, service.resolve(tenant, selection).getModelName());
        assertThrows(IllegalArgumentException.class, () -> service.resolve("tenant-b", selection));
        verify(models, never()).findOrMaterialize(anyString(), anyString(), anyString(), any());
        when(models.listByType(tenant, ModelType.VIDEO)).thenReturn(List.of(textOnly, video("existing", name)));
        assertEquals(1, service.digitalHumanModels(tenant).size());
        setting.setEnabled(false);
        when(settings.isEnabled(tenant, "qwen", name, ModelType.VIDEO)).thenReturn(false);
        assertTrue(service.digitalHumanModels(tenant).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> service.resolve(tenant, selection));
    }

    @Test
    void resolvesOnlyAnEnabledTenantSpeechModel() {
        when(models.resolveEndpoint(entity))
                .thenReturn(ModelEndpoint.builder()
                        .modelName(entity.getModelName())
                        .modelType(ModelType.TTS)
                        .providerName("qwen")
                        .apiKey("configured-key")
                        .build());
        assertNotNull(service.narrator("tenant-a", "tts-id"));
        assertThrows(IllegalArgumentException.class, () -> service.narrator("tenant-b", "tts-id"));
        verify(models, times(1)).resolveEndpoint(entity);
    }

    @Test
    void rejectsDisabledModelWrongTypeAndDisabledPredefinedModelBeforeResolvingSecrets() {
        entity.setEnabled(false);
        assertThrows(IllegalArgumentException.class, () -> service.narrator("tenant-a", "tts-id"));
        entity.setEnabled(true);
        entity.setModelType(ModelType.VIDEO);
        assertThrows(IllegalArgumentException.class, () -> service.narrator("tenant-a", "tts-id"));
        entity.setModelType(ModelType.TTS);
        when(definitions.findPredefined("tenant-a", "qwen", entity.getModelName(), ModelType.TTS))
                .thenReturn(new PredefinedModelEntity());
        assertThrows(IllegalArgumentException.class, () -> service.narrator("tenant-a", "tts-id"));
        verify(models, never()).resolveEndpoint(any(ModelEntity.class));
    }
}
