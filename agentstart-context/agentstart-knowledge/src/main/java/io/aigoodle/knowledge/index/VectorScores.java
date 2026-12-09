package io.aigoodle.knowledge.index;

/** Keep platform similarity thresholds stable when SDK backends expose differently scaled scores. */
public final class VectorScores {
    private VectorScores() {}

    public static double reciprocalDistance(double nativeScore) {
        return nativeScore > 0 ? 2.0 - 1.0 / nativeScore : Double.NEGATIVE_INFINITY;
    }

    public static double elasticsearch(String metric, double nativeScore) {
        return "l2_norm".equals(metric)
                ? 1.0 - Math.sqrt(Math.max(0, 1.0 / nativeScore - 1.0))
                : 2.0 * nativeScore - 1.0;
    }
}
