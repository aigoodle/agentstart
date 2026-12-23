package io.aigoodle.knowledge.index;

import java.util.function.Predicate;

/** Per-query retrieval policy. Filters run before the final top-k, including index generation. */
public record VectorSearchRequest(String query, int topK, double similarityThreshold, Predicate<IndexDocument> filter) {
    public String getQuery() {
        return query;
    }

    public int getTopK() {
        return topK;
    }

    public double getSimilarityThreshold() {
        return similarityThreshold;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String query;
        private int topK = 4;
        private double threshold;
        private Predicate<IndexDocument> filter = ignored -> true;

        public Builder query(String value) {
            query = value;
            return this;
        }

        public Builder topK(int value) {
            topK = value;
            return this;
        }

        public Builder similarityThreshold(double value) {
            threshold = value;
            return this;
        }

        public Builder filter(Predicate<IndexDocument> value) {
            filter = value;
            return this;
        }

        public VectorSearchRequest build() {
            if (topK < 1) throw new IllegalArgumentException("topK must be positive");
            return new VectorSearchRequest(query, topK, threshold, filter);
        }
    }
}
