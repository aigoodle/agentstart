package io.aigoodle.model.runtime;

import io.aigoodle.model.provider.ModelEndpoint;
import org.springframework.ai.embedding.EmbeddingModel;

@FunctionalInterface
public interface EmbeddingModelDecorator {
    EmbeddingModel decorate(EmbeddingModel model, ModelEndpoint endpoint);
}
