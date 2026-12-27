package io.aigoodle.knowledge.chunk;

import io.aigoodle.knowledge.config.ProcessRule;
import java.util.List;

/** Immutable token budget, overlap, and separator policy for recursive text splitting. */
public record TextSplitSettings(List<String> separators, int maximumTokens, int overlapTokens) {

    public TextSplitSettings {
        separators = separators == null ? List.of() : List.copyOf(separators);
        maximumTokens = Math.max(1, maximumTokens);
        overlapTokens = Math.clamp(overlapTokens, 0, maximumTokens);
    }

    public static TextSplitSettings withoutOverlap(List<String> separators, int maximumTokens) {
        return new TextSplitSettings(separators, maximumTokens, 0);
    }

    public static TextSplitSettings afterPrefix(ProcessRule rule, String prefix) {
        int available = Math.max(1, rule.getChunkTokens() - TokenCounter.count(prefix));
        int overlap = rule.getOverlapTokens();
        if (!prefix.isEmpty()) overlap = overlapForShortSlice(overlap, available);
        return new TextSplitSettings(rule.getSeparators(), available, overlap);
    }

    // When a prefix or a separator shrinks the window, reserve at least 20% for new text.
    static int overlapForShortSlice(int requested, int tokens) {
        return Math.min(requested, (int) (tokens * 4L / 5));
    }
}
