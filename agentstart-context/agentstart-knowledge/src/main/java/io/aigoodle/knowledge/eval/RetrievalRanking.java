package io.aigoodle.knowledge.eval;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Per-query binary relevance. Repeated hits keep their rank but can only earn gain once. */
public record RetrievalRanking(
        double recallAtK, double precisionAtK, double reciprocalRank, double ndcgAtK, Set<String> found) {
    public RetrievalRanking {
        found = Set.copyOf(found);
    }

    public static RetrievalRanking compute(Set<String> relevant, List<String> ranked, int topK) {
        if (topK <= 0) throw new IllegalArgumentException("topK must be positive");
        Set<String> found = new HashSet<>();
        double reciprocalRank = 0;
        double dcg = 0;
        for (int i = 0; i < Math.min(topK, ranked.size()); i++) {
            String id = ranked.get(i);
            if (!relevant.contains(id) || !found.add(id)) continue;
            if (found.size() == 1) reciprocalRank = 1d / (i + 1);
            dcg += discount(i);
        }
        double ideal = 0;
        for (int i = 0; i < Math.min(topK, relevant.size()); i++) ideal += discount(i);
        return new RetrievalRanking(
                relevant.isEmpty() ? 0 : (double) found.size() / relevant.size(),
                (double) found.size() / topK,
                reciprocalRank,
                ideal == 0 ? 0 : dcg / ideal,
                found);
    }

    private static double discount(int rankIndex) {
        return Math.log(2) / Math.log(2 + rankIndex);
    }
}
