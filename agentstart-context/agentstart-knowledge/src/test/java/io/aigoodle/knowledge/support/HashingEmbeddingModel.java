package io.aigoodle.knowledge.support;

import io.aigoodle.ai.embedding.EmbeddingModel;
import java.util.Locale;

/**
 * Deterministic bag-of-words hashing embedding for offline tests: shared tokens
 * produce overlapping dimensions, so semantically similar text yields high cosine
 * similarity. No network, fully reproducible.
 */
public class HashingEmbeddingModel implements EmbeddingModel {

    private final int dim;

    public HashingEmbeddingModel(int dim) {
        this.dim = dim;
    }

    public String getModelName() {
        return "hashing";
    }

    public int getDimensions() {
        return dim;
    }

    public reactor.core.publisher.Mono<io.aigoodle.ai.embedding.EmbeddingResponse> embed(
            io.aigoodle.ai.content.ContentBlock block) {
        return reactor.core.publisher.Mono.fromSupplier(() -> {
            var floats = encode(((io.aigoodle.ai.content.TextBlock) block).getText());
            var vector = new double[floats.length];
            for (int i = 0; i < vector.length; i++) vector[i] = floats[i];
            return new io.aigoodle.ai.embedding.EmbeddingResponse(vector, null);
        });
    }

    public float[] encode(String text) {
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
