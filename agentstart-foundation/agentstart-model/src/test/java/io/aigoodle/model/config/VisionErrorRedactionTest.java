package io.aigoodle.model.config;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter;
import io.aigoodle.model.runtime.ModelClient;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class VisionErrorRedactionTest {
    @Test
    void modelErrorsDoNotLeakInputFramesToWorkflowExceptions() {
        var sdk = new io.agentscope.core.model.Model() {
            public String getModelName() {
                return "mock";
            }

            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return Flux.error(new RuntimeException("Unsupported data:image/jpeg;base64,ABC"));
            }
        };
        var msg = ChatMessage.builder()
                .role(MessageRole.USER)
                .content(List.of(new ImageInputBlock("image/jpeg", new byte[] {1, 2})))
                .build();
        var client = ModelClient.create(AgentScopeModelAdapter.chat(sdk));
        var error = assertThrows(
                IllegalStateException.class, () -> client.prompt().messages(msg).call());
        assertFalse(error.getMessage().contains("base64"));
        assertNull(error.getCause());
    }
}
