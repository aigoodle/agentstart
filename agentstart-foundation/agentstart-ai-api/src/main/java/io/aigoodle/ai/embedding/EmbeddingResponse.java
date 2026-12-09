package io.aigoodle.ai.embedding;

public final class EmbeddingResponse {
    private final double[] embedding;
    private final EmbeddingUsage usage;

    public EmbeddingResponse(double[] embedding, EmbeddingUsage usage) {
        this.embedding = embedding.clone();
        this.usage = usage;
    }

    public double[] getEmbedding() {
        return embedding.clone();
    }

    public EmbeddingUsage getUsage() {
        return usage;
    }
}
