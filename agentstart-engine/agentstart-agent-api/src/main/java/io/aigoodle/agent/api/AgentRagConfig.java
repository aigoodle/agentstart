package io.aigoodle.agent.api;

/** Additive retrieval instructions and hard per-execution retrieval limits. */
public record AgentRagConfig(String promptSupplement, int maxQueries, int maxRounds, int topK) {
    public AgentRagConfig {
        maxQueries = bounded(maxQueries, 6, 12);
        maxRounds = bounded(maxRounds, 3, 6);
        topK = bounded(topK, 6, 20);
    }

    public static AgentRagConfig defaults() {
        return new AgentRagConfig(null, 6, 3, 6);
    }

    private static int bounded(int value, int fallback, int maximum) {
        if (value < 0 || value > maximum) throw new IllegalArgumentException("Invalid Agent RAG limit: " + value);
        return value == 0 ? fallback : value;
    }
}
