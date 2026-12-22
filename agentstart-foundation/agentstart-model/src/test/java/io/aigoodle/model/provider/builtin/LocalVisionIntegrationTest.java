package io.aigoodle.model.provider.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.chat.MessageRole;
import io.aigoodle.ai.content.ImageInputBlock;
import io.aigoodle.ai.content.TextBlock;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.runtime.ModelClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Opt-in check against the local Ollama native and OpenAI-compatible APIs. */
@EnabledIfEnvironmentVariable(named = "LOCAL_RED_PNG", matches = ".+")
class LocalVisionIntegrationTest {
    @Test
    void bothTransportsDeliverAnImage() throws Exception {
        var image = new ImageInputBlock("image/png", Files.readAllBytes(Path.of(System.getenv("LOCAL_RED_PNG"))));
        var question = TextBlock.builder().text("Name the image color in one English word.").build();
        var message = ChatMessage.builder()
                .role(MessageRole.USER)
                .content(List.of(question, image))
                .build();
        for (var provider : List.of(new OllamaModelProvider(), BuiltinModelProviders.vllm())) {
            String url = "http://127.0.0.1:11434" + ("vllm".equals(provider.getName()) ? "/v1" : "");
            var endpoint = ModelEndpoint.builder()
                    .providerName(provider.getName())
                    .baseUrl(url)
                    .modelName("gemma3:4b")
                    .build();
            assertThat(provider.listRemoteModels(endpoint)).anyMatch(m -> "gemma3:4b".equals(m.getModelId()));
            var client = ModelClient.create(provider.createChatModel(endpoint));
            assertThat(client.prompt().messages(message).call().content())
                    .as(provider.getName())
                    .containsIgnoringCase("red");
        }
    }
}
