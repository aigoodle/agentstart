package io.aigoodle.knowledge.elasticsearch;

import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import io.agentscope.core.rag.store.ElasticsearchStore;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.*;
import io.aigoodle.knowledge.index.agentscope.AgentScopeVectorIndex;

/** Native AgentScope Elasticsearch; authenticated/shared-client mode uses the same VDB contract. */
public class ElasticsearchVectorStoreFactory implements VectorStoreFactory {
    private final Rest5Client client;
    private final ElasticsearchStoreProperties properties;

    public ElasticsearchVectorStoreFactory(Rest5Client client, ElasticsearchStoreProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    public AgentScopeVectorIndex create(DatasetEntity dataset, EmbeddingModel embeddings) {
        try {
            return createNative(dataset, embeddings);
        } catch (io.agentscope.core.rag.exception.VectorStoreException error) {
            throw new IllegalStateException("Native vector store initialization failed", error);
        }
    }

    private AgentScopeVectorIndex createNative(DatasetEntity dataset, EmbeddingModel embeddings)
            throws io.agentscope.core.rag.exception.VectorStoreException {
        int dimensions = properties.getDimensions() > 0 ? properties.getDimensions() : embeddings.getDimensions();
        if (dimensions != embeddings.getDimensions())
            throw new IllegalArgumentException("Vector dimensions differ from the embedding model");
        if ((properties.getApiKey() != null && !properties.getApiKey().isBlank())
                || properties.getUris().size() != 1
                || properties.getSimilarity() != ElasticsearchStoreProperties.SimilarityFunction.cosine)
            return new AgentScopeVectorIndex(
                    new SharedElasticsearchStore(
                            client,
                            indexName(dataset, properties),
                            dimensions,
                            properties.getSimilarity().name()),
                    embeddings,
                    32,
                    () -> {},
                    score -> VectorScores.elasticsearch(
                            properties.getSimilarity().name(), score));
        var store = ElasticsearchStore.builder()
                .url(properties.getUris().getFirst())
                .indexName(indexName(dataset, properties))
                .dimensions(dimensions)
                .username(properties.getUsername())
                .password(properties.getPassword())
                .build();
        return new AgentScopeVectorIndex(
                store,
                embeddings,
                32,
                () -> {
                    try {
                        client.performRequest(new co.elastic.clients.transport.rest5_client.low_level.Request(
                                "POST", "/" + indexName(dataset, properties) + "/_refresh"));
                    } catch (java.io.IOException error) {
                        throw new IllegalStateException("Elasticsearch index refresh failed", error);
                    }
                },
                score -> VectorScores.elasticsearch(properties.getSimilarity().name(), score));
    }

    static String indexName(DatasetEntity dataset, ElasticsearchStoreProperties properties) {
        return properties.getIndexPrefix() + VectorNamespace.suffix(dataset);
    }
}
