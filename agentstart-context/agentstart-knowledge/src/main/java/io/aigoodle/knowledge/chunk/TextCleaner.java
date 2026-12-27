package io.aigoodle.knowledge.chunk;

import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.enums.ChunkingTemplate;
import io.aigoodle.knowledge.reader.MarkdownDocumentReader;
import java.util.regex.Pattern;

/**
 * Pre-processing cleanup applied before chunking, mirroring Dify's process rules.
 */
public final class TextCleaner {

    private static final Pattern REPEATED_HORIZONTAL_WHITESPACE = Pattern.compile("[ \\t\\x0B\\f]+");
    private static final Pattern EXCESSIVE_NEWLINES = Pattern.compile("\\n{3,}");
    private static final Pattern URL = Pattern.compile("https?://\\S+");
    private static final Pattern EMAIL_ADDRESS = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private TextCleaner() {}

    public static String clean(String text, ProcessRule rule) {
        return clean(text, rule, false);
    }

    static String clean(String text, ProcessRule rule, boolean preserveWhitespace) {
        if (text == null) {
            return "";
        }
        String cleanedText = text.replace("\r\n", "\n").replace("\r", "\n");
        if (rule.isRemoveUrlsEmails()) {
            cleanedText = URL.matcher(cleanedText).replaceAll(" ");
            cleanedText = EMAIL_ADDRESS.matcher(cleanedText).replaceAll(" ");
        }
        if (!preserveWhitespace && rule.isRemoveExtraWhitespace()) {
            boolean markdown = rule.getTemplate() == ChunkingTemplate.MARKDOWN
                    || rule.getTemplate() == ChunkingTemplate.STRUCTURE_AWARE;
            cleanedText = markdown && (cleanedText.contains("```") || cleanedText.contains("~~~"))
                    ? cleanOutsideFences(cleanedText)
                    : normalizeWhitespace(cleanedText);
        }
        return preserveWhitespace ? cleanedText.stripTrailing() : cleanedText.strip();
    }

    private static String normalizeWhitespace(String text) {
        String compact = REPEATED_HORIZONTAL_WHITESPACE.matcher(text).replaceAll(" ");
        return EXCESSIVE_NEWLINES.matcher(compact).replaceAll("\n\n");
    }

    private static String cleanOutsideFences(String text) {
        StringBuilder result = new StringBuilder(text.length());
        String fence = null;
        int start = 0;
        int offset = 0;
        for (var lines = text.lines().iterator(); lines.hasNext(); ) {
            String line = lines.next();
            if (fence == null) {
                fence = MarkdownDocumentReader.openingFence(line);
                if (fence != null) {
                    result.append(normalizeWhitespace(text.substring(start, offset)));
                    start = offset;
                }
            } else if (MarkdownDocumentReader.closesFence(line, fence)) {
                result.append(text, start, offset + line.length());
                start = offset + line.length();
                fence = null;
            }
            offset += line.length() + 1;
        }
        if (fence == null) result.append(normalizeWhitespace(text.substring(start)));
        else result.append(text, start, text.length());
        return result.toString();
    }
}
