package io.aigoodle.model.options;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.ai.chat.ChatOptions;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChatOptionsFactoryTest {

    @Test
    void preservesQwenModelNameWhenBuildingPerRequestOptions() {
        ChatOptions options = (ChatOptions)
                ChatOptionsFactory.buildFromSettings("qwen", "qwen3.7-plus", Map.of("enable_thinking", false));

        assertThat(options.getAdditionalBodyParams()).containsEntry("enable_thinking", false);
    }

    @Test
    void preservesOllamaModelNameWhenBuildingPerRequestOptions() {
        ChatOptions options =
                (ChatOptions) ChatOptionsFactory.buildFromSettings("ollama", "qwen3:8b", Map.of("temperature", 0.4));

        assertThat(options.getTemperature()).isEqualTo(0.4);
    }
}
