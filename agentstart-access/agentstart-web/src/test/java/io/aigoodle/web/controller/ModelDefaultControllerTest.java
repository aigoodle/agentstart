package io.aigoodle.web.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.aigoodle.model.enums.DefaultModelType;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ProviderModelSettingsService;
import io.aigoodle.web.dto.model.GroupedModelView;
import io.aigoodle.web.dto.model.GroupedProviderView;
import io.aigoodle.web.service.ModelCatalogQueryService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ModelDefaultControllerTest {
    @Test
    void savesVisionSlotWhileEnablingTheUnderlyingLlm() {
        var settings = mock(ProviderModelSettingsService.class);
        var queries = mock(ModelCatalogQueryService.class);
        var model = new GroupedModelView();
        model.setProviderName("openai");
        model.setModelName("vision");
        model.setModelType("LLM");
        var provider = new GroupedProviderView();
        provider.setModelList(List.of(model));
        when(queries.groupedModelsByType("default")).thenReturn(Map.of("VISION", List.of(provider)));
        var controller = new ModelController(null, null, null, null, settings, queries);
        controller.setModelDefault("openai", "vision", ModelType.LLM, DefaultModelType.VISION);
        verify(settings).setDefault("default", "openai", "vision", DefaultModelType.VISION);
        verify(settings).setEnabled("default", "openai", "vision", ModelType.LLM, true);
        verifyNoMoreInteractions(settings);
    }

    @Test
    void visionRejectsVideoWhileVideoDefaultsRemainSelectable() {
        var settings = mock(ProviderModelSettingsService.class);
        var queries = mock(ModelCatalogQueryService.class);
        var model = new GroupedModelView();
        model.setProviderName("qwen");
        model.setModelName("wan2.6-t2v");
        model.setModelType("VIDEO");
        var provider = new GroupedProviderView();
        provider.setModelList(List.of(model));
        when(queries.groupedModelsByType("default")).thenReturn(Map.of("VISION", List.of(provider)));
        var controller = new ModelController(null, null, null, null, settings, queries);
        assertThatThrownBy(
                        () -> controller.setModelDefault("qwen", "wan2.6-t2v", ModelType.LLM, DefaultModelType.VISION))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(settings);
        assertThatThrownBy(() ->
                        controller.setModelDefault("qwen", "wan2.6-t2v", ModelType.VIDEO, DefaultModelType.VISION))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(settings);
        controller.setModelDefault("qwen", "wan2.6-t2v", ModelType.VIDEO, null);
        verify(settings).setDefault("default", "qwen", "wan2.6-t2v", ModelType.VIDEO);
        verify(settings).setEnabled("default", "qwen", "wan2.6-t2v", ModelType.VIDEO, true);
    }

    @Test
    void rejectsNonVisionModelsBeforeWritingAndKeepsLegacyDefaultRequestsWorking() {
        var settings = mock(ProviderModelSettingsService.class);
        var queries = mock(ModelCatalogQueryService.class);
        when(queries.groupedModelsByType("default")).thenReturn(Map.of("VISION", List.of()));
        var controller = new ModelController(null, null, null, null, settings, queries);
        assertThatThrownBy(() -> controller.setModelDefault("openai", "text", ModelType.LLM, DefaultModelType.VISION))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> controller.setModelDefault("openai", "image", ModelType.IMAGE, DefaultModelType.VISION))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(settings);
        controller.setModelDefault("openai", "text", ModelType.LLM, null);
        verify(settings).setDefault("default", "openai", "text", ModelType.LLM);
    }
}
