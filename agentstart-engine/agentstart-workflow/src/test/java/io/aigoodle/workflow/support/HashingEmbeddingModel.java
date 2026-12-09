package io.aigoodle.workflow.support;

/** Deterministic bag-of-words hashing embedding for offline workflow+RAG tests. */
public class HashingEmbeddingModel {

    private final int dim;

    public HashingEmbeddingModel(int dim) {
        this.dim = dim;
    }

    public float[] embed(String text) {
        float[] vec = new float[dim];
        for (String token : text.toLowerCase().split("[^\\p{Alnum}]+")) {
            if (!token.isBlank()) {
                vec[Math.floorMod(token.hashCode(), dim)] += 1.0f;
            }
        }
        double norm = 0;
        for (float v : vec) {
            norm += v * v;
        }
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < dim; i++) {
                vec[i] /= (float) norm;
            }
        }
        return vec;
    }

    public int dimensions() {
        return dim;
    }
}
