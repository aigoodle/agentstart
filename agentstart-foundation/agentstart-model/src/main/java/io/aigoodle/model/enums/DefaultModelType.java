package io.aigoodle.model.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;

/** Default slots; VISION is visual understanding, IMAGE and VIDEO are generation tasks. */
public enum DefaultModelType {
    LLM("llm"),
    VISION("vision"),
    /** Compatibility with the former combined visual entry; not offered for new selections. */
    VISION_VIDEO("vision-video"),
    /** Compatibility with the former combined visual entry; not offered for new selections. */
    VISION_IMAGE("vision-image"),
    VIDEO("video"),
    IMAGE("image"),
    TEXT_EMBEDDING("text-embedding"),
    RERANK("rerank"),
    SPEECH2TEXT("speech2text"),
    TTS("tts"),
    MODERATION("moderation");

    @EnumValue
    private final String value;

    DefaultModelType(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    public static DefaultModelType from(ModelType type) {
        return type == null ? null : valueOf(type.name());
    }
}
