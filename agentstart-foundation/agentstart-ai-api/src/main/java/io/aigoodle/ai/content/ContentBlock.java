package io.aigoodle.ai.content;

@com.fasterxml.jackson.annotation.JsonTypeInfo(
        use = com.fasterxml.jackson.annotation.JsonTypeInfo.Id.NAME,
        property = "kind")
@com.fasterxml.jackson.annotation.JsonSubTypes({
    @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = TextBlock.class, name = "text"),
    @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = ThinkingBlock.class, name = "thinking"),
    @com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = StructuredBlock.class, name = "structured")
})
public sealed interface ContentBlock permits TextBlock, ThinkingBlock, StructuredBlock, ImageInputBlock {
    String getType();
}
