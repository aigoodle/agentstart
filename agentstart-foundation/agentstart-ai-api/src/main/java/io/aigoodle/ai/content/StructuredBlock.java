package io.aigoodle.ai.content;
/** Serializable extension data for rich content, tools, and provider additions. */
@lombok.Value
@lombok.Builder
public class StructuredBlock implements ContentBlock {
    String type;
    java.util.Map<String, Object> data;

    @com.fasterxml.jackson.annotation.JsonCreator
    public StructuredBlock(
            @com.fasterxml.jackson.annotation.JsonProperty("type") String type,
            @com.fasterxml.jackson.annotation.JsonProperty("data") java.util.Map<String, Object> data) {
        this.type = java.util.Objects.requireNonNull(type);
        this.data = io.aigoodle.ai.util.ValueData.snapshot(data);
    }
}
