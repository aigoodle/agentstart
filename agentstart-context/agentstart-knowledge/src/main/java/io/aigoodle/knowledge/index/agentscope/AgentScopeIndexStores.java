package io.aigoodle.knowledge.index.agentscope;
/** Backend construction belongs to adapter wiring, never to the vector SPI. */
public final class AgentScopeIndexStores {
    private AgentScopeIndexStores() {}

    public static io.aigoodle.knowledge.index.VectorIndex create(io.aigoodle.ai.embedding.EmbeddingModel model) {
        return new AgentScopeVectorIndex(inMemory(model.getDimensions()), model);
    }

    public static io.agentscope.core.rag.store.VDBStoreBase inMemory(int dimensions) {
        return io.agentscope.core.rag.store.InMemoryStore.builder()
                .dimensions(dimensions)
                .build();
    }
}
