package io.aigoodle.ai.chat;

@lombok.Value
@lombok.Builder
public class ToolSchema {
    String name, description;
    java.util.Map<String, Object> parameters;
    Boolean strict;

    public ToolSchema(String name, String description, java.util.Map<String, Object> parameters, Boolean strict) {
        this.name = name;
        this.description = description;
        this.parameters = io.aigoodle.ai.util.ValueData.snapshot(parameters);
        this.strict = strict;
    }
}
