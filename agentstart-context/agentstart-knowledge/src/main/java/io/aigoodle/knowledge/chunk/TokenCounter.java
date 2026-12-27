package io.aigoodle.knowledge.chunk;

/**
 * Cheap, dependency-free token estimator that works for mixed CJK/Latin text:
 * each CJK character counts as one token and every ~4 non-CJK characters count as
 * one token (close to typical BPE behaviour). Good enough for chunk sizing without
 * pulling in a tokenizer model.
 */
public final class TokenCounter {

    private TokenCounter() {}

    public static int count(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return (int) ((units(text, 0, text.length(), Integer.MAX_VALUE, false) + 3) / 4);
    }

    static int boundary(String text, int start, int limit, int tokens) {
        return (int) units(text, start, limit, tokens, true);
    }

    private static long units(String text, int start, int limit, int tokens, boolean returnBoundary) {
        boolean forward = start <= limit;
        long total = 0;
        int i = start;
        while (i != limit) {
            int cp = forward ? text.codePointAt(i) : text.codePointBefore(i);
            int cost = Character.isWhitespace(cp) ? 0 : isCjk(cp) ? 4 : 1;
            if (total + cost > tokens * 4L) break;
            total += cost;
            i += forward ? Character.charCount(cp) : -Character.charCount(cp);
        }
        return returnBoundary ? i : total;
    }

    public static boolean isCjk(int c) {

        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
                || block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.HANGUL_SYLLABLES;
    }
}
