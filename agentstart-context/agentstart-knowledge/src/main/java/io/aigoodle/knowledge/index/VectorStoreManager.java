package io.aigoodle.knowledge.index;

import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.model.service.ModelService;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Provides a {@link VectorIndex} per dataset. The default implementation is an
 * in-memory {@link InMemoryStore} bound to the dataset's embedding model, so the
 * module works with zero external infrastructure; a custom {@link VectorStoreFactory}
 * bean can swap in Elasticsearch/Milvus/PgVector per dataset.
 * <p>
 * Each dataset owning its own store means dataset isolation is structural — no
 * tenant/dataset filter is needed on similarity search.
 */
public class VectorStoreManager implements AutoCloseable {

    private record StoreKey(String tenantId, String datasetId) {
        private StoreKey {
            tenantId = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        }
    }

    private record StoreEntry(EmbeddingModel embedding, VectorIndex index) {}

    private final ModelService modelService;
    private final VectorStoreFactory factory;
    private final VectorIndexBackend backend;
    private final ConcurrentHashMap<StoreKey, StoreEntry> stores = new ConcurrentHashMap<>();

    public VectorStoreManager(ModelService modelService, VectorStoreFactory factory) {
        this(modelService, factory, null);
    }

    public VectorStoreManager(ModelService modelService, VectorStoreFactory factory, VectorIndexBackend backend) {
        this.backend = backend;
        this.modelService = modelService;
        this.factory = factory;
    }

    public boolean hasVectorIndex(DatasetEntity dataset) {
        return dataset.getEmbeddingModelId() != null
                && !dataset.getEmbeddingModelId().isBlank();
    }

    public boolean requiresNativeReindex() {
        return factory != null && factory.requiresNativeReindex();
    }

    void verifyStoredVectors(DatasetEntity dataset, java.util.Set<String> vectorIds) {
        if (factory instanceof JdbcVectorStoreFactory jdbc) jdbc.verifyStoredVectors(dataset, vectorIds);
    }

    public void requireSearchable(DatasetEntity dataset) {
        if (factory != null && factory.requiresNativeReindex() && "SPRING_AI".equals(dataset.getVectorEngine()))
            throw new io.aigoodle.common.exception.PlatformException(
                    "vector_reindex_required",
                    "This external index must be rebuilt for the current backend before retrieval",
                    null);
    }

    public VectorIndex getStore(DatasetEntity dataset) {
        StoreKey key = new StoreKey(dataset.getTenantId(), dataset.getId());
        var embedding = modelService.getEmbeddingModel(dataset.getTenantId(), dataset.getEmbeddingModelId());
        return stores.compute(key, (ignored, current) -> {
                    if (current != null && current.embedding() == embedding) return current;
                    var replacement = new StoreEntry(embedding, create(dataset, embedding));
                    if (current != null) current.index().close();
                    return replacement;
                })
                .index();
    }

    private VectorIndex create(DatasetEntity dataset, EmbeddingModel embeddingModel) {
        if (factory != null) {
            VectorIndex custom = factory.create(dataset, embeddingModel);
            if (custom != null) {
                return custom;
            }
        }
        // 仅在没有外部工厂接管时解析默认实现，外部向量库可以完全独立部署。
        var selected = backend != null ? backend : VectorIndexBackend.discover(VectorIndexBackend.class);
        return selected.inMemory(embeddingModel);
    }

    public void close() {
        stores.forEach((key, value) -> {
            if (stores.remove(key, value)) value.index().close();
        });
    }

    public void evict(String datasetId) {
        stores.forEach((key, value) -> {
            if (key.datasetId().equals(datasetId) && stores.remove(key, value))
                value.index().close();
        });
    }

    public void evict(String tenantId, String datasetId) {
        var removed = stores.remove(new StoreKey(tenantId, datasetId));
        if (removed != null) removed.index().close();
    }
}
