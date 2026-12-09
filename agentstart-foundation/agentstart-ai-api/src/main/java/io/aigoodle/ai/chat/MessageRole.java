package io.aigoodle.ai.chat;

public enum MessageRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL;

    @com.fasterxml.jackson.annotation.JsonValue
    public String wireValue() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    @com.fasterxml.jackson.annotation.JsonCreator
    public static MessageRole parse(String value) {
        return valueOf(value.toUpperCase(java.util.Locale.ROOT));
    }
}
