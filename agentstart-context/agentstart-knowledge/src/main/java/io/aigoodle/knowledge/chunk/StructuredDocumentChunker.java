package io.aigoodle.knowledge.chunk;

import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.enums.ChunkingTemplate;
import io.aigoodle.knowledge.reader.model.BlockType;
import io.aigoodle.knowledge.reader.model.DocumentBlock;
import io.aigoodle.knowledge.reader.model.ParsedDocument;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Converts parsed semantic blocks into chunks without losing source attribution. */
public class StructuredDocumentChunker {
    // Whitespace is free in the token estimate, but padded headings and table rows still consume heap.
    private static final int MAX_CONTEXT_CHARS_PER_TOKEN = 8;
    private final ChunkerRegistry registry;

    public StructuredDocumentChunker(ChunkerRegistry registry) {
        this.registry = registry;
    }

    public List<Chunk> chunk(ParsedDocument document, ProcessRule rule, Map<String, Object> baseMetadata) {
        if (document == null) return List.of();
        if (rule.getTemplate() != ChunkingTemplate.STRUCTURE_AWARE) {
            return registry.get(rule.getTemplate())
                    .chunk(TextCleaner.clean(document.text(), rule), rule, documentMetadata(document, baseMetadata));
        }
        return splitBlocks(document, rule, baseMetadata);
    }

    public static List<Chunk> splitBlocks(ParsedDocument document, ProcessRule rule, Map<String, Object> baseMetadata) {
        List<Chunk> chunks = new ArrayList<>();
        Map<String, Object> commonMetadata = documentMetadata(document, baseMetadata);
        String activeHeading = "";
        for (DocumentBlock block : document.getBlocks()) {
            if (block.getType() == BlockType.HEADING || block.getType() == BlockType.TITLE) {
                activeHeading = block.getHeadingPath() == null ? block.getText() : block.getHeadingPath();
                continue;
            }
            if (block.needsOcr()) continue;
            boolean structured = block.getType() == BlockType.TABLE || block.getType() == BlockType.CODE;
            String cleaned = TextCleaner.clean(block.getText(), rule, structured);
            if (cleaned.isBlank()) continue;
            String heading =
                    block.getHeadingPath() == null || block.getHeadingPath().isBlank()
                            ? activeHeading
                            : block.getHeadingPath();
            String prefix = headingPrefix(rule, heading, cleaned);
            List<String> pieces;
            if (structured && rule.isProtectStructuredBlocks()) {
                int budget = Math.max(1, rule.getChunkTokens());
                int size = TokenCounter.count(cleaned);
                if (size <= budget) {
                    if (size + TokenCounter.count(prefix) > budget) prefix = "";
                    pieces = List.of(cleaned);
                } else {
                    pieces = splitStructured(cleaned, block.getType(), budget - TokenCounter.count(prefix));
                }
            } else {
                pieces = RecursiveSplitter.split(cleaned, TextSplitSettings.afterPrefix(rule, prefix), structured);
            }
            for (String piece : pieces) {
                Map<String, Object> metadata = new HashMap<>(commonMetadata);
                metadata.putAll(block.getMetadata());
                metadata.put("blockIndex", block.getIndex());
                metadata.put("blockType", block.getType().name().toLowerCase());
                if (block.getPage() != null) metadata.put("page", block.getPage());
                if (heading != null && !heading.isBlank()) metadata.put("heading", heading);
                String content = prefix + piece;
                chunks.add(new Chunk(content, chunks.size(), metadata));
            }
        }
        return chunks;
    }

    public static String headingPrefix(ProcessRule rule, String heading, String content) {
        if (!rule.isIncludeHeadingContext() || heading == null || heading.isBlank()) return "";
        int size = TokenCounter.count(heading);
        int available = rule.getChunkTokens() - size;
        // Retain long paths in metadata instead of repeating them for only a few new tokens.
        boolean large = size > available || heading.length() > (long) MAX_CONTEXT_CHARS_PER_TOKEN * rule.getChunkTokens();
        if (available <= 0 || (large && TokenCounter.count(content) > available)) return "";
        return heading + "\n";
    }

    private static List<String> splitStructured(String text, BlockType type, int budget) {
        String header = "";
        String body = text;
        if (type == BlockType.TABLE) {
            String[] parts = text.split("\n", 3);
            if (parts.length == 3 && parts[1].matches("[| :\\-]+")) {
                String candidate = parts[0] + "\n" + parts[1] + "\n";
                // A large header stays in the source and is split once like any other row.
                if (TokenCounter.count(candidate) <= budget / 2
                        && candidate.length() <= (long) MAX_CONTEXT_CHARS_PER_TOKEN * budget) {
                    header = candidate;
                    body = parts[2];
                }
            }
        }
        int available = budget - TokenCounter.count(header);
        List<String> rows = RecursiveSplitter.split(body, TextSplitSettings.withoutOverlap(List.of("\n"), available), true);
        if (header.isEmpty()) return rows;
        List<String> pieces = new ArrayList<>(rows.size());
        for (String piece : rows) {
            pieces.add(header + piece);
        }
        return pieces;
    }

    private static Map<String, Object> documentMetadata(ParsedDocument document, Map<String, Object> baseMetadata) {
        Map<String, Object> metadata = new HashMap<>(baseMetadata);
        metadata.putAll(document.getMetadata());
        if (document.getParser() != null) metadata.put("parser", document.getParser());
        if (document.getMediaType() != null) metadata.put("mediaType", document.getMediaType());
        metadata.put("pageCount", document.pageCount());
        if (document.getTitle() != null) metadata.put("documentTitle", document.getTitle());
        metadata.entrySet().removeIf(entry -> entry.getValue() == null);
        return metadata;
    }
}
