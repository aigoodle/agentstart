package io.aigoodle.knowledge.pgvector;

import io.aigoodle.ai.content.TextBlock;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.memory.*;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;

/** Native embeddings; SQL owner/conversation predicates must precede personal-memory top-k. */
public final class PgVectorMemoryIndex implements LongTermMemoryIndex {
    private final JdbcTemplate jdbc;
    private final ModelService models;
    private final PgVectorMemoryProperties properties;
    private final Set<String> initialized = ConcurrentHashMap.newKeySet();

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

    private String table() {
        return properties.getSchemaName() + "." + properties.getTableName();
    }

    private void initialize() {
        if (!properties.isInitializeSchema() || initialized.contains(table())) return;
        synchronized (initialized) {
            if (initialized.contains(table())) return;
            jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector");
            jdbc.execute("CREATE SCHEMA IF NOT EXISTS " + properties.getSchemaName());
            jdbc.execute("CREATE TABLE IF NOT EXISTS " + table()
                    + " (id uuid PRIMARY KEY, content text, metadata jsonb, embedding vector("
                    + properties.getDimensions() + "))");
            jdbc.execute("CREATE INDEX IF NOT EXISTS " + properties.getTableName() + "_as_hnsw ON " + table()
                    + " USING hnsw (embedding vector_cosine_ops)");
            initialized.add(table());
        }
    }

    private String vector(String tenant, String text) {
        var model = properties.getEmbeddingModelId() == null
                        || properties.getEmbeddingModelId().isBlank()
                ? models.getDefaultInstance(tenant, ModelType.TEXT_EMBEDDING).getEmbeddingModel()
                : models.getEmbeddingModel(tenant, properties.getEmbeddingModelId());
        var response = model.embed(TextBlock.builder().text(text).build()).block();
        if (response == null || response.getEmbedding().length != properties.getDimensions())
            throw new IllegalArgumentException("Personal memory vector dimension mismatch");
        return Arrays.toString(response.getEmbedding());
    }

    public void upsert(MemoryItem item) {
        initialize();
        var metadata = new HashMap<String, Object>(item.metadata());
        metadata.put("tenantId", item.tenantId());
        metadata.put("ownerId", item.ownerId());
        metadata.put("tier", item.tier().name());
        metadata.put("createdAt", item.createdAt().toString());
        metadata.put("updatedAt", item.updatedAt().toString());
        if (item.conversationId() != null) metadata.put("conversationId", item.conversationId());
        jdbc.update(
                "INSERT INTO " + table()
                        + " AS existing (id,content,metadata,embedding) VALUES (?::uuid,?,?::jsonb,?::vector) ON CONFLICT (id) DO UPDATE SET content=EXCLUDED.content,metadata=EXCLUDED.metadata,embedding=EXCLUDED.embedding WHERE existing.metadata->>'tenantId'=EXCLUDED.metadata->>'tenantId' AND existing.metadata->>'ownerId'=EXCLUDED.metadata->>'ownerId'",
                item.id(),
                item.content(),
                JsonUtils.toJson(metadata),
                vector(item.tenantId(), item.content()));
    }

    public void delete(String tenant, String owner, String id) {
        jdbc.update(
                "DELETE FROM " + table()
                        + " WHERE id = ?::uuid AND metadata->>'tenantId' = ? AND metadata->>'ownerId' = ?",
                id,
                tenant,
                owner);
    }

    public List<Match> search(MemoryQuery query) {
        if (query.ownerId() == null || query.ownerId().isBlank())
            throw new IllegalArgumentException("Personal vector search requires ownerId");
        initialize();
        var values = new ArrayList<Object>();
        values.add(vector(query.tenantId(), query.query()));
        values.add(query.tenantId());
        values.add(query.ownerId());
        String conversation = "";
        if (query.conversationId() != null) {
            conversation = " AND metadata->>'conversationId' = ?";
            values.add(query.conversationId());
        }
        values.add(properties.getSimilarityThreshold());
        values.add((int) Math.min(1000L, (long) query.limit() * 8));
        return jdbc.query(
                "SELECT id,score FROM (SELECT id,1-(embedding <=> ?::vector) AS score FROM " + table()
                        + " WHERE metadata->>'tenantId' = ? AND metadata->>'ownerId' = ?" + conversation
                        + ") scoped WHERE score >= ? ORDER BY score DESC LIMIT ?",
                (rs, row) -> new Match(rs.getString("id"), rs.getDouble("score")),
                values.toArray());
    }
}
