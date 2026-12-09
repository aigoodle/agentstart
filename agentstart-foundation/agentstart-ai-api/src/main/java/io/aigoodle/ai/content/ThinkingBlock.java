package io.aigoodle.ai.content;

@lombok.Value
@lombok.Builder
public class ThinkingBlock implements ContentBlock {
    String thinking;
    java.util.Map<String, Object> metadata;

    @com.fasterxml.jackson.annotation.JsonCreator
    public ThinkingBlock(
            @com.fasterxml.jackson.annotation.JsonProperty("thinking") String thinking,
            @com.fasterxml.jackson.annotation.JsonProperty("metadata") java.util.Map<String, Object> metadata) {
        this.thinking = java.util.Objects.requireNonNullElse(thinking, "");
        this.metadata = io.aigoodle.ai.util.ValueData.snapshot(metadata);
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getType() {
        return "thinking";
    }
}
