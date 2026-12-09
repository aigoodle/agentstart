package io.aigoodle.server.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic bag-of-words hashing embedding for offline tests: shared tokens
 * produce overlapping dimensions, so semantically similar text yields high cosine
 * similarity. No network, fully reproducible.
 */
public class HashingEmbeddingModel {

    private final int dim;

    public HashingEmbeddingModel(int dim) {
        this.dim = dim;
    }

    public float[] embed(String text) {
        float[] vec = new float[dim];
        for (String token : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (token.isBlank()) continue;
            int h = Math.floorMod(token.hashCode(), dim);
            vec[h] += 1.0f;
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
