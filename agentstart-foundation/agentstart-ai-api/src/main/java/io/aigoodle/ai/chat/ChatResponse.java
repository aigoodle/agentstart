package io.aigoodle.ai.chat;

@lombok.Value
@lombok.Builder
public class ChatResponse {
    String id;
    java.util.List<io.aigoodle.ai.content.ContentBlock> content;
    ChatUsage usage;
    String finishReason;
    java.util.Map<String, Object> metadata;

    public ChatResponse(
            String id,
            java.util.List<io.aigoodle.ai.content.ContentBlock> content,
            ChatUsage usage,
            String finishReason,
            java.util.Map<String, Object> metadata) {
        this.id = id;
        this.content = content == null ? java.util.List.of() : java.util.List.copyOf(content);
        this.usage = usage;
        this.finishReason = finishReason;
        this.metadata = io.aigoodle.ai.util.ValueData.snapshot(metadata);
    }
}
