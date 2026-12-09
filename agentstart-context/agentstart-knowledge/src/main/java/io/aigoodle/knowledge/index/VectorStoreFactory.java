package io.aigoodle.knowledge.index;

import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;

/**
 * Extension point for plugging an external vector store (Elasticsearch, Milvus,
 * PgVector, ...) per dataset. Return {@code null} to fall back to the in-memory
 * default. Publish one implementation as a Spring bean to override globally.
 */
public interface VectorStoreFactory {

    /** Existing Spring AI external indexes use a different physical schema. */
    default boolean requiresNativeReindex() {
        return true;
    }

    VectorIndex create(DatasetEntity dataset, EmbeddingModel embeddingModel);
}
