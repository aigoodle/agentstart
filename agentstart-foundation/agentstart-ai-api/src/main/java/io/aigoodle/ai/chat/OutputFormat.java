package io.aigoodle.ai.chat;
/** Framework-neutral structured response request. */
@lombok.Value
@lombok.Builder
public class OutputFormat {
    public enum Type {
        TEXT,
        JSON_OBJECT,
        JSON_SCHEMA
    }

    Type type;
    String name;
    java.util.Map<String, Object> schema;
    Boolean strict;

    public OutputFormat(Type type, String name, java.util.Map<String, Object> schema, Boolean strict) {
        this.type = type;
        this.name = name;
        this.schema = schema == null ? null : io.aigoodle.ai.util.ValueData.snapshot(schema);
        this.strict = strict;
    }
}
