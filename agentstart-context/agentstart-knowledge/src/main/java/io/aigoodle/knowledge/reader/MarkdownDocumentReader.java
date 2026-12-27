package io.aigoodle.knowledge.reader;

import io.aigoodle.knowledge.reader.model.BlockType;
import io.aigoodle.knowledge.reader.model.DocumentBlock;
import io.aigoodle.knowledge.reader.model.ParsedDocument;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Passes Markdown through verbatim so the {@code MarkdownChunker} can use its
 * headings. Note: Spring AI's markdown reader eagerly parses to Document, dropping
 * headings — we keep the raw text instead.
 */
public class MarkdownDocumentReader implements DocumentReader {

    public static final String NAME = "markdown";

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public boolean supports(String filename) {
        if (filename == null) {
            return false;
        }
        String lower = filename.toLowerCase();
        return lower.endsWith(".md") || lower.endsWith(".markdown") || lower.endsWith(".mdown");
    }

    @Override
    public String read(byte[] bytes, String filename) {
        return bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String filename) {
        String markdown = read(bytes, filename).replace("\r\n", "\n").replace('\r', '\n');
        List<DocumentBlock> blocks = new ArrayList<>();
        List<String> headings = new ArrayList<>();
        String headingPath = "";
        StringBuilder body = new StringBuilder();
        BlockType bodyType = BlockType.PARAGRAPH;
        String fence = null;
        for (String line : markdown.split("\n", -1)) {
            String stripped = line.stripLeading();
            if (fence != null) {
                body.append(line).append('\n');
                if (closesFence(stripped, fence)) {
                    flush(blocks, body, BlockType.CODE, headingPath);
                    fence = null;
                    bodyType = BlockType.PARAGRAPH;
                }
                continue;
            }
            fence = openingFence(stripped);
            if (fence != null) {
                flush(blocks, body, bodyType, headingPath);
                bodyType = BlockType.CODE;
                body.append(line).append('\n');
                continue;
            }
            if (stripped.matches("#{1,6}\\s+.*")) {
                flush(blocks, body, bodyType, headingPath);
                int level = 0;
                while (stripped.charAt(level) == '#') level++;
                String title = stripped.substring(level + 1).strip();
                headingPath = ParserSupport.updateHeading(headings, level, title);
                ParserSupport.add(blocks, BlockType.HEADING, title, null, level, headingPath, Map.of());
                continue;
            }
            BlockType nextType = stripped.contains("|")
                    ? BlockType.TABLE
                    : stripped.matches("(?:[-*+] |\\d+[.)] ).*") ? BlockType.LIST_ITEM : BlockType.PARAGRAPH;
            if (nextType != bodyType) flush(blocks, body, bodyType, headingPath);
            bodyType = nextType;
            body.append(line).append('\n');
            if (line.isBlank()) flush(blocks, body, bodyType, headingPath);
        }
        flush(blocks, body, bodyType, headingPath);
        return ParsedDocument.builder()
                .filename(filename)
                .parser(NAME)
                .mediaType("text/markdown")
                .blocks(blocks)
                .metadata(Map.of("blockCount", blocks.size()))
                .build();
    }

    /** Retain the full delimiter so three backticks cannot close a four-backtick fence. */
    public static String openingFence(String line) {
        String stripped = line.stripLeading();
        if (!stripped.startsWith("```") && !stripped.startsWith("~~~")) return null;
        int length = 3;
        while (length < stripped.length() && stripped.charAt(length) == stripped.charAt(0)) length++;
        return stripped.substring(0, length);
    }

    public static boolean closesFence(String line, String fence) {
        String stripped = line.strip();
        return stripped.startsWith(fence) && stripped.chars().allMatch(c -> c == fence.charAt(0));
    }

    private static void flush(List<DocumentBlock> blocks, StringBuilder body, BlockType type, String heading) {
        String text = body.toString().strip();
        body.setLength(0);
        ParserSupport.add(blocks, type, text, null, null, heading, Map.of());
    }
}
