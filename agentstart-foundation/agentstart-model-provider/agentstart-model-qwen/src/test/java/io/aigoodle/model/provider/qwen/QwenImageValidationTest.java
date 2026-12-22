package io.aigoodle.model.provider.qwen;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import org.junit.jupiter.api.Test;

class QwenImageValidationTest {
    @Test
    void explainsWhenTheQwenImageModelIsNotSupported() {
        var endpoint = ModelEndpoint.builder().modelType(ModelType.IMAGE).modelName("qwen-image-plus")
                .apiKey("test").build();
        var error = assertThrows(IllegalArgumentException.class, () -> new QwenImageModel(endpoint));
        assertTrue(error.getMessage().contains("qwen-image-plus"));
        assertTrue(error.getMessage().contains("qwen-image-2.0"));
    }

    @Test
    void registersAndCreatesBothQwenImageThreeModels() {
        var provider = new QwenModelProvider();
        for (String name : java.util.List.of("qwen-image-3.0", "qwen-image-3.0-pro")) {
            assertTrue(provider.predefinedModels().stream().anyMatch(model -> name.equals(model.getModel())
                    && model.getModelType() == ModelType.IMAGE));
            var endpoint = ModelEndpoint.builder().modelType(ModelType.IMAGE).modelName(name).apiKey("test").build();
            assertNotNull(provider.createImageModel(endpoint));
        }
    }
}
