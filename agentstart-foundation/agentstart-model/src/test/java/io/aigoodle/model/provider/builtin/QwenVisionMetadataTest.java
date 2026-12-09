package io.aigoodle.model.provider.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.model.enums.ModelFeature;
import io.aigoodle.model.enums.ModelType;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class QwenVisionMetadataTest {
    @Test
    void qwenVlPresetsAndRemoteModelsRetainLlmTypeAndCarryVisionCapability() {
        var presets = BuiltinModelProviders.qwen().predefinedModels();
        assertThat(presets.stream()
                        .filter(model -> model.getModel().equals("qwen-vl-max"))
                        .findFirst()
                        .orElseThrow()
                        .getFeatures())
                .contains(ModelFeature.VISION);
        var response = Map.<String, Object>of("data", List.of(Map.of("id", "qwen-vl-max", "owned_by", "system")));
        for (var mapper : List.of(new RemoteModelCatalogMapper(presets), new RemoteModelCatalogMapper(List.of()))) {
            var model = mapper.fromResponse(response).get(0);
            assertThat(model.getModelId()).isEqualTo("qwen-vl-max");
            assertThat(model.getModelType()).isEqualTo(ModelType.LLM);
            assertThat(model.getFeatures()).contains(ModelFeature.VISION);
        }
    }

    @Test
    void enrichesOldMetadataWithoutDroppingFlagsOrReclassifyingUnrelatedModels() {
        var stored = Set.of(ModelFeature.STREAM);
        assertThat(BuiltinModelProviders.enrichKnownFeatures("qwen-vl-max", ModelType.LLM, stored))
                .containsExactlyInAnyOrder(ModelFeature.VISION, ModelFeature.STREAM);
        assertThat(stored).containsExactly(ModelFeature.STREAM);
        assertThat(BuiltinModelProviders.enrichKnownFeatures("qwen-max", ModelType.LLM, Set.of()))
                .isEmpty();
        assertThat(BuiltinModelProviders.enrichKnownFeatures("wan2.6-t2v", ModelType.VIDEO, Set.of()))
                .isEmpty();
    }
}
