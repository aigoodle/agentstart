package io.aigoodle.agent.context;

import io.aigoodle.agent.api.ChatArtifactTurn;
import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.chat.MessageRole;
import java.util.Map;

/** Request-only material. Keep it separate from the durable query and all system instructions. */
public final class ArtifactPrompt {
    private ArtifactPrompt() {}

    public static ChatMessage userMessage(ChatArtifactTurn turn, boolean memoryEnabled) {
        if (turn == null) return null;
        String material = turn.userContext(memoryEnabled);
        if (material.isEmpty()) return null;
        return ChatMessage.builder()
                .role(MessageRole.USER)
                .metadata(Map.of("transientFileContext", true))
                .textContent(material)
                .build();
    }
}
