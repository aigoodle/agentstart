package io.aigoodle.knowledge.index;

import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Builds a JDBC vector index per dataset so embeddings are persisted in the same
 * relational database as the rest of the data. Enabled by publishing this as a bean
 * (the auto-configuration does so when {@code spring-agent.knowledge.vector-store=jdbc}).
 */
public class JdbcVectorStoreFactory implements VectorStoreFactory {

    public static final String DEFAULT_TABLE = "goodle_embeddings";

    private final JdbcTemplate jdbcTemplate;
    private final String tableName;
    private final JdbcVectorIndexBackend backend;

    public JdbcVectorStoreFactory(JdbcTemplate jdbcTemplate, String tableName) {
        this(jdbcTemplate, tableName, null);
    }

    public JdbcVectorStoreFactory(JdbcTemplate jdbcTemplate, String tableName, JdbcVectorIndexBackend backend) {
        this.backend = backend;
        this.jdbcTemplate = jdbcTemplate;
        String configuredTableName = tableName == null || tableName.isBlank() ? DEFAULT_TABLE : tableName;
        this.tableName = JdbcVectorStoreConfiguration.requireValidTableName(configuredTableName);
    }

    void verifyStoredVectors(DatasetEntity dataset, java.util.Set<String> vectorIds) {
        var missing = new java.util.HashSet<>(vectorIds);
        jdbcTemplate.query(
                "SELECT id FROM " + tableName + " WHERE tenant_id = ? AND dataset_id = ? AND embedding IS NOT NULL",
                (org.springframework.jdbc.core.RowCallbackHandler) row -> missing.remove(row.getString(1)),
                dataset.getTenantId(),
                dataset.getId());
        if (!missing.isEmpty()) throw new IllegalStateException("候选索引缺少已存储的向量。");
    }

    @Override
    public boolean requiresNativeReindex() {
        return false;
    }

    @Override
    public VectorIndex create(DatasetEntity dataset, EmbeddingModel embeddingModel) {
        JdbcVectorStoreConfiguration configuration =
                new JdbcVectorStoreConfiguration(dataset.getTenantId(), dataset.getId(), tableName);
        var selected = backend != null ? backend : VectorIndexBackend.discover(JdbcVectorIndexBackend.class);
        return selected.jdbc(jdbcTemplate, embeddingModel, configuration);
    }
}
