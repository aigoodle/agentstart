package io.aigoodle.knowledge.index;

import io.aigoodle.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.JdbcTemplate;

/** JDBC 适配器沿用宿主的数据源、事务设置及经过验证的租户和数据集范围。 */
public interface JdbcVectorIndexBackend extends VectorIndexBackend {
    VectorIndex jdbc(JdbcTemplate jdbc, EmbeddingModel embedding, JdbcVectorStoreConfiguration configuration);
}
