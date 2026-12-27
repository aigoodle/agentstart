package io.aigoodle.knowledge.reader.model;

import java.util.HashMap;
import java.util.Map;
import lombok.Builder;
import lombok.Data;
import lombok.extern.jackson.Jacksonized;

/** One ordered, attributable unit in a parsed document. */
@Data
@Builder
@Jacksonized
public class DocumentBlock {
    private int index;
    private BlockType type;
    private String text;
    private Integer page;
    private Integer headingLevel;
    private String headingPath;

    public boolean needsOcr() {
        return type == BlockType.IMAGE && Boolean.TRUE.equals(metadata.get("ocrRequired"));
    }

    @Builder.Default
    private Map<String, Object> metadata = new HashMap<>();
}
