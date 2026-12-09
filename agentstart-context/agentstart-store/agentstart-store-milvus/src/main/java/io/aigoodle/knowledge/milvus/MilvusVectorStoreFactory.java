package io.aigoodle.knowledge.milvus;

import io.agentscope.core.rag.store.MilvusStore;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.*;
import io.aigoodle.knowledge.index.agentscope.AgentScopeVectorIndex;
import io.milvus.v2.common.IndexParam;

/** Uses AgentScope's native Milvus V2 store and native document schema. */
public class MilvusVectorStoreFactory implements VectorStoreFactory {
    private final MilvusStoreProperties properties;

    public MilvusVectorStoreFactory(MilvusStoreProperties properties) {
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
        if (properties.getIndexType() != io.milvus.param.IndexType.AUTOINDEX
                || !"vector".equals(properties.getEmbeddingFieldName()))
            throw new IllegalArgumentException(
                    "AgentScope Milvus requires index-type=AUTOINDEX and embedding-field-name=vector");
        int dimensions = properties.getDimensions() > 0 ? properties.getDimensions() : embeddings.getDimensions();
        if (dimensions != embeddings.getDimensions())
            throw new IllegalArgumentException("Vector dimensions differ from the embedding model");
        String uri = properties.getUri();
        if (uri == null || uri.isBlank()) uri = "http://" + properties.getHost() + ":" + properties.getPort();
        var builder = MilvusStore.builder()
                .uri(uri)
                .collectionName(properties.getCollectionPrefix() + VectorNamespace.suffix(dataset))
                .databaseName(properties.getDatabaseName())
                .dimensions(dimensions)
                .metricType(
                        IndexParam.MetricType.valueOf(properties.getMetricType().name()));
        if (properties.getToken() != null && !properties.getToken().isBlank()) builder.token(properties.getToken());
        else {
            builder.username(properties.getUsername());
            builder.password(properties.getPassword());
        }
        return new AgentScopeVectorIndex(
                builder.build(),
                embeddings,
                32,
                () -> {},
                properties.getMetricType() == io.milvus.param.MetricType.L2
                        ? VectorScores::reciprocalDistance
                        : java.util.function.DoubleUnaryOperator.identity());
    }
}
