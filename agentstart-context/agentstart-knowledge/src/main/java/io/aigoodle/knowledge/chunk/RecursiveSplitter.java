package io.aigoodle.knowledge.chunk;

import java.util.ArrayList;
import java.util.List;

/** Splits source slices on preferred literal separators, counting overlap within the token budget. */
public final class RecursiveSplitter {
    // Bound amplification as we go, before a near-full overlap exhausts the heap.
    private static final int MAX_OUTPUT_FACTOR = 16;

    private RecursiveSplitter() {}

    public static List<String> split(String text, TextSplitSettings settings) {
        return split(text, settings, false);
    }

    public static List<String> split(String text, TextSplitSettings settings, boolean preserveWhitespace) {
        if (text == null || text.isBlank()) return List.of();
        List<String> chunks = new ArrayList<>();
        int budget = settings.maximumTokens();
        int overlap = Math.min(settings.overlapTokens(), budget - 1);
        long outputLength = 0;
        int previousEnd = 0;
        int start = 0;
        while (start < text.length()) {
            int end = TokenCounter.boundary(text, start, text.length(), budget);
            String slice = text.substring(start, end);
            int effectiveOverlap = overlap;
            if (end < text.length()) {
                for (String separator : settings.separators()) {
                    if (separator.isEmpty()) continue;
                    int offset = slice.lastIndexOf(separator);
                    if (offset < 0) continue;
                    int boundary = start + offset + separator.length();
                    if (boundary <= previousEnd || !hasContent(text, previousEnd, boundary)) continue;
                    if (Character.isHighSurrogate(text.charAt(boundary - 1))
                            && Character.isLowSurrogate(text.charAt(boundary))) continue;
                    if (boundary < end) {
                        end = boundary;
                        slice = text.substring(start, end);
                        // A separator can leave less room for overlap than the configured budget.
                        if (overlap > 0) {
                            effectiveOverlap = TextSplitSettings.overlapForShortSlice(overlap, TokenCounter.count(slice));
                        }
                    }
                    break;
                }
            }
            if (hasContent(text, previousEnd, end)) {
                String content = preserveWhitespace ? slice : slice.strip();
                outputLength += content.length();
                if (outputLength > (long) MAX_OUTPUT_FACTOR * end) {
                    throw new IllegalArgumentException("分段重叠过大，输出超过已处理原文的 " + MAX_OUTPUT_FACTOR + " 倍，请减小重叠长度");
                }
                chunks.add(content);
            }
            if (end == text.length()) break;
            int next = effectiveOverlap == 0 ? end : TokenCounter.boundary(text, end, start, effectiveOverlap);
            start = next <= start ? end : next;
            previousEnd = end;
        }
        return chunks;
    }

    private static boolean hasContent(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (!Character.isWhitespace(text.charAt(i))) return true;
        }
        return false;
    }

    /** @deprecated Use {@link #split(String, TextSplitSettings)}. */
    @Deprecated(forRemoval = false)
    public static List<String> split(String text, List<String> separators, int maximumTokens, int overlapTokens) {
        return split(text, new TextSplitSettings(separators, maximumTokens, overlapTokens));
    }
}
