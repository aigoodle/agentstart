package io.aigoodle.knowledge.chunk.template;

import io.aigoodle.knowledge.chunk.Chunk;
import io.aigoodle.knowledge.chunk.Chunker;
import io.aigoodle.knowledge.chunk.StructuredDocumentChunker;
import io.aigoodle.knowledge.reader.MarkdownDocumentReader;
import java.nio.charset.StandardCharsets;
import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.enums.ChunkingTemplate;
import java.util.List;
import java.util.Map;

/**
 * Structure-first splitter inspired by RAGFlow's title chunker. It protects fenced
 * code and Markdown tables, tracks the heading hierarchy and only applies recursive
 * token splitting inside oversized semantic sections.
 */
public class StructureAwareChunker implements Chunker {

    @Override
    public ChunkingTemplate template() {
        return ChunkingTemplate.STRUCTURE_AWARE;
    }

    @Override
    public List<Chunk> chunk(String text, ProcessRule rule, Map<String, Object> baseMetadata) {
        var document = new MarkdownDocumentReader().parse(
                (text == null ? "" : text).getBytes(StandardCharsets.UTF_8), "input.md");
        return StructuredDocumentChunker.splitBlocks(document, rule, baseMetadata);
    }
}
