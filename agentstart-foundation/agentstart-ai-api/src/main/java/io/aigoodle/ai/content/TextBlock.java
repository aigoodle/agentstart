package io.aigoodle.ai.content;

@lombok.Value
@lombok.Builder
public class TextBlock implements ContentBlock {
    String text;

    @com.fasterxml.jackson.annotation.JsonCreator
    public TextBlock(@com.fasterxml.jackson.annotation.JsonProperty("text") String text) {
        this.text = java.util.Objects.requireNonNullElse(text, "");
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public String getType() {
        return "text";
    }
}
