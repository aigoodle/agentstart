package io.aigoodle.server.support;

import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.AbstractModelProvider;
import io.aigoodle.model.provider.CredentialSchema;
import io.aigoodle.model.provider.ModelEndpoint;
import java.util.Set;

/**
 * Test model provider that yields a {@link HashingEmbeddingModel}, registered as a
 * Spring bean so the model registry discovers it like any third-party provider.
 */
public class FakeEmbeddingProvider extends AbstractModelProvider {

    @Override
    public String getName() {
        return "fake";
    }

    @Override
    public Set<ModelType> supportedModelTypes() {
        return Set.of(ModelType.TEXT_EMBEDDING);
    }

    @Override
    public CredentialSchema credentialSchema() {
        return CredentialSchema.of();
    }

    @Override
    public EmbeddingModel createEmbeddingModel(ModelEndpoint endpoint) {
        Integer dim = endpoint.intProperty("dimensions");
        var delegate = new HashingEmbeddingModel(dim == null ? 256 : dim);
        return new EmbeddingModel() {
            public String getModelName() {
                return endpoint.getModelName();
            }

            public int getDimensions() {
                return dim == null ? 256 : dim;
            }

            public reactor.core.publisher.Mono<io.aigoodle.ai.embedding.EmbeddingResponse> embed(
                    io.aigoodle.ai.content.ContentBlock block) {
                return reactor.core.publisher.Mono.fromSupplier(() -> {
                    var vector = delegate.embed(((io.aigoodle.ai.content.TextBlock) block).getText());
                    double[] result = new double[vector.length];
                    for (int i = 0; i < vector.length; i++) result[i] = vector[i];
                    return new io.aigoodle.ai.embedding.EmbeddingResponse(result, null);
                });
            }
        };
    }
}
