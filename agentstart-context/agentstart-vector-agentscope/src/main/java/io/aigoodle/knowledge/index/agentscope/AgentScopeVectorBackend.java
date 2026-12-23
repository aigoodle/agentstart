package io.aigoodle.knowledge.index.agentscope;

import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.index.JdbcVectorIndexBackend;
import io.aigoodle.knowledge.index.JdbcVectorStore;
import io.aigoodle.knowledge.index.JdbcVectorStoreConfiguration;
import io.aigoodle.knowledge.index.VectorIndex;
import org.springframework.jdbc.core.JdbcTemplate;

/** 使用 SDK 完成向量化与检索，索引的租户隔离、缓存和释放仍由知识库管理。 */
public final class AgentScopeVectorBackend implements JdbcVectorIndexBackend {
    @Override
    public VectorIndex inMemory(EmbeddingModel embedding) {
        return AgentScopeIndexStores.create(embedding);
    }

    @Override
    public VectorIndex jdbc(JdbcTemplate jdbc, EmbeddingModel embedding, JdbcVectorStoreConfiguration configuration) {
        return new JdbcVectorStore(jdbc, embedding, configuration);
    }
}
