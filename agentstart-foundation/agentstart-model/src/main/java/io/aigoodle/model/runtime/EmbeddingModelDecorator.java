package io.aigoodle.model.runtime;

import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.model.provider.ModelEndpoint;

@FunctionalInterface
public interface EmbeddingModelDecorator {
    EmbeddingModel decorate(EmbeddingModel model, ModelEndpoint endpoint);
}
