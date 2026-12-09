package io.aigoodle.knowledge.pgvector;

import io.agentscope.core.rag.store.PgVectorStore;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.*;
import io.aigoodle.knowledge.index.agentscope.AgentScopeVectorIndex;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** AgentScope pgvector adapter. Existing Spring AI tables are retained for explicit reindexing. */
public class PgVectorStoreFactory implements VectorStoreFactory {
    private final PgVectorStoreProperties properties;
    private final Environment environment;

    public PgVectorStoreFactory(JdbcTemplate jdbc, PgVectorStoreProperties properties) {
        this(jdbc, properties, null);
    }

    public PgVectorStoreFactory(JdbcTemplate jdbc, PgVectorStoreProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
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
        if (!properties.isInitializeSchema() || properties.getIndexType() != PgVectorStoreProperties.IndexType.HNSW)
            throw new IllegalArgumentException(
                    "AgentScope pgvector currently requires initialize-schema=true and index-type=HNSW");
        String url = value(properties.getJdbcUrl(), "spring.datasource.url");
        if (url == null || !url.startsWith("jdbc:postgresql:"))
            throw new IllegalArgumentException("Configure a PostgreSQL jdbc-url for AgentScope pgvector");
        int dimensions = properties.getDimensions() > 0 ? properties.getDimensions() : embeddings.getDimensions();
        if (dimensions != embeddings.getDimensions())
            throw new IllegalArgumentException("Vector dimensions differ from the embedding model");
        var distance =
                switch (properties.getDistanceType()) {
                    case COSINE_DISTANCE -> PgVectorStore.DistanceType.COSINE;
                    case EUCLIDEAN_DISTANCE -> PgVectorStore.DistanceType.L2;
                    case NEGATIVE_INNER_PRODUCT -> PgVectorStore.DistanceType.INNER_PRODUCT;
                };
        var backend = PgVectorStore.builder()
                .jdbcUrl(url)
                .username(value(properties.getUsername(), "spring.datasource.username"))
                .password(value(properties.getPassword(), "spring.datasource.password"))
                .schema(properties.getSchemaName())
                .tableName(properties.getTablePrefix() + VectorNamespace.suffix(dataset))
                .dimensions(dimensions)
                .distanceType(distance)
                .build();
        return new AgentScopeVectorIndex(
                backend,
                embeddings,
                properties.getMaxDocumentBatchSize(),
                () -> {},
                distance == PgVectorStore.DistanceType.L2
                        ? VectorScores::reciprocalDistance
                        : java.util.function.DoubleUnaryOperator.identity());
    }

    private String value(String explicit, String key) {
        return explicit != null ? explicit : environment == null ? null : environment.getProperty(key);
    }
}
