package io.aigoodle.ai.chat;

@lombok.Value
@lombok.Builder
public class ChatMessage {
    String id;
    String name;
    MessageRole role;
    java.util.List<io.aigoodle.ai.content.ContentBlock> content;
    java.util.Map<String, Object> metadata;
    String timestamp;
    ChatUsage usage;

    @com.fasterxml.jackson.annotation.JsonCreator
    public ChatMessage(
            @com.fasterxml.jackson.annotation.JsonProperty("id") String id,
            @com.fasterxml.jackson.annotation.JsonProperty("name") String name,
            @com.fasterxml.jackson.annotation.JsonProperty("role") MessageRole role,
            @com.fasterxml.jackson.annotation.JsonProperty("content")
                    java.util.List<io.aigoodle.ai.content.ContentBlock> content,
            @com.fasterxml.jackson.annotation.JsonProperty("metadata") java.util.Map<String, Object> metadata,
            @com.fasterxml.jackson.annotation.JsonProperty("timestamp") String timestamp,
            @com.fasterxml.jackson.annotation.JsonProperty("usage") ChatUsage usage) {
        this.id = id == null ? java.util.UUID.randomUUID().toString() : id;
        this.name = name;
        this.role = java.util.Objects.requireNonNull(role);
        this.timestamp = timestamp == null ? java.time.Instant.now().toString() : timestamp;
        this.usage = usage;
        this.content = content == null ? java.util.List.of() : java.util.List.copyOf(content);
        this.metadata = io.aigoodle.ai.util.ValueData.snapshot(metadata);
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getTextContent() {
        return content.stream()
                .filter(io.aigoodle.ai.content.TextBlock.class::isInstance)
                .map(io.aigoodle.ai.content.TextBlock.class::cast)
                .map(io.aigoodle.ai.content.TextBlock::getText)
                .collect(java.util.stream.Collectors.joining());
    }

    public static class ChatMessageBuilder {
        public ChatMessageBuilder textContent(String value) {
            return content(java.util.List.of(io.aigoodle.ai.content.TextBlock.builder()
                    .text(value == null ? "" : value)
                    .build()));
        }
    }
}
