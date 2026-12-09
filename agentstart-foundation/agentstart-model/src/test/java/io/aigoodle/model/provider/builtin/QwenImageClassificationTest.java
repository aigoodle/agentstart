package io.aigoodle.model.provider.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.RemoteModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class QwenImageClassificationTest {
    @Test
    void classifiesQwenImageBaseProAndDatedVersionsAsImageWithoutChatFeatures() {
        var ids = List.of("qwen-image-2.0", "qwen-image-2.0-2026-03-03", "qwen-image-2.0-pro");
        var mapper = new RemoteModelCatalogMapper(BuiltinModelProviders.qwen().predefinedModels());
        var models = mapper.fromResponse(
                Map.of("data", ids.stream().map(id -> Map.of("id", id)).toList()));
        assertThat(models).hasSize(3).allSatisfy(model -> {
            assertThat(model.getModelType()).isEqualTo(ModelType.IMAGE);
            assertThat(model.getFeatures()).isEmpty();
        });
        assertThat(RemoteModel.inferModelType("Qwen/Qwen-Image-2.0-Pro")).isEqualTo(ModelType.IMAGE);
        assertThat(RemoteModel.inferModelType("qwen-vl-max")).isEqualTo(ModelType.LLM);
        assertThat(RemoteModel.inferModelType("qwen3-vl-embedding")).isEqualTo(ModelType.TEXT_EMBEDDING);
        assertThat(RemoteModel.inferModelType("image-understanding-chat")).isEqualTo(ModelType.LLM);
    }
}
