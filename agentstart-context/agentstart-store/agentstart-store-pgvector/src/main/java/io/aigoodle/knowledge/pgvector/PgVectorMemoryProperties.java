package io.aigoodle.knowledge.pgvector;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties("spring-agent.memory.pgvector")
public class PgVectorMemoryProperties {
    private String schemaName = "public";
    private String tableName = "personal_memory_vectors";
    private int dimensions = 1536;
    private boolean initializeSchema = false;
    /** Empty means each tenant's default EMBEDDING model. Use one embedding space per table. */
    private String embeddingModelId;

    private double similarityThreshold = .5;
    /** Optional dedicated PostgreSQL connection; empty reuses the primary datasource. */
    private String url;

    private String username;
    private String password;
}
