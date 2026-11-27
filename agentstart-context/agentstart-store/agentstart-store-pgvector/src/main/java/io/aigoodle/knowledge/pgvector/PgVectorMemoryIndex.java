package io.aigoodle.knowledge.pgvector;

import io.aigoodle.memory.*;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.jdbc.core.JdbcTemplate;

/** Tenant + person filtered BEFORE similarity top-k; application id is provenance, never ownership. */
public final class PgVectorMemoryIndex implements LongTermMemoryIndex {
    private final JdbcTemplate jdbc;
    private final ModelService models;
    private final PgVectorMemoryProperties properties;
    private final Map<String, VectorStore> stores = new ConcurrentHashMap<>();

    public PgVectorMemoryIndex(JdbcTemplate jdbc, ModelService models, PgVectorMemoryProperties properties) {
        this.jdbc = jdbc;
        this.models = models;
        this.properties = properties;
        if (properties.getDimensions() < 1 || properties.getDimensions() > 2000)
            throw new IllegalArgumentException("Memory HNSW dimensions must be between 1 and 2000");
        if (!properties.getSchemaName().matches("[a-zA-Z_][a-zA-Z0-9_]*")
                || !properties.getTableName().matches("[a-zA-Z_][a-zA-Z0-9_]*"))
            throw new IllegalArgumentException("Invalid memory vector schema/table identifier");
    }

    private VectorStore store(String tenant) {
        return stores.computeIfAbsent(tenant, ignored -> {
            var embedding = properties.getEmbeddingModelId() == null
                            || properties.getEmbeddingModelId().isBlank()
                    ? models.getDefaultInstance(tenant, ModelType.TEXT_EMBEDDING)
                            .getEmbeddingModel()
                    : models.getEmbeddingModel(tenant, properties.getEmbeddingModelId());
            var store = PgVectorStore.builder(jdbc, embedding)
                    .schemaName(properties.getSchemaName())
                    .vectorTableName(properties.getTableName())
                    .dimensions(properties.getDimensions())
                    .initializeSchema(properties.isInitializeSchema())
                    .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                    .indexType(PgVectorStore.PgIndexType.HNSW)
                    .build();
            try {
                store.afterPropertiesSet();
            } catch (Exception failure) {
                throw new IllegalStateException("Personal memory pgvector initialization failed", failure);
            }
            return store;
        });
    }

    @Override
    public void upsert(MemoryItem item) {
        var metadata = new HashMap<String, Object>(item.metadata());
        metadata.put("tenantId", item.tenantId());
        metadata.put("ownerId", item.ownerId());
        metadata.put("tier", item.tier().name());
        metadata.put("createdAt", item.createdAt().toString());
        metadata.put("updatedAt", item.updatedAt().toString());
        if (item.conversationId() != null) metadata.put("conversationId", item.conversationId());
        store(item.tenantId())
                .add(List.of(Document.builder()
                        .id(item.id())
                        .text(item.content())
                        .metadata(metadata)
                        .build()));
    }

    @Override
    public void delete(String tenant, String owner, String id) {
        // Explicit scoped SQL deletion needs no embedding API and works during model outages.
        jdbc.update(
                "DELETE FROM " + properties.getSchemaName() + "." + properties.getTableName()
                        + " WHERE id = ?::uuid AND metadata->>'tenantId' = ? AND metadata->>'ownerId' = ?",
                id,
                tenant,
                owner);
    }

    @Override
    public List<Match> search(MemoryQuery query) {
        if (query.ownerId() == null || query.ownerId().isBlank())
            throw new IllegalArgumentException("Personal vector search requires ownerId");
        var builder = new FilterExpressionBuilder();
        var filter = builder.and(builder.eq("tenantId", query.tenantId()), builder.eq("ownerId", query.ownerId()));
        if (query.conversationId() != null)
            filter = builder.and(filter, builder.eq("conversationId", query.conversationId()));
        var hits = store(query.tenantId())
                .similaritySearch(SearchRequest.builder()
                        .query(query.query())
                        .topK((int) Math.min(1000L, (long) query.limit() * 8))
                        .similarityThreshold(properties.getSimilarityThreshold())
                        .filterExpression(filter.build())
                        .build());
        if (hits == null) return List.of();
        return hits.stream()
                .map(hit -> new Match(hit.getId(), hit.getScore() == null ? 0 : hit.getScore()))
                .toList();
    }
}
