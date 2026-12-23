package io.aigoodle.knowledge.index.agentscope;

import io.agentscope.core.embedding.EmbeddingModel;
import io.agentscope.core.rag.knowledge.SimpleKnowledge;
import io.agentscope.core.rag.model.*;
import io.agentscope.core.rag.store.*;
import io.agentscope.core.rag.store.dto.SearchDocumentDto;
import io.aigoodle.knowledge.index.*;
import java.util.*;
import reactor.core.publisher.*;

/** Platform indexing operations backed by AgentScope Knowledge and VDBStoreBase. */
public class AgentScopeVectorIndex implements VectorIndex {
    private final VDBStoreBase backend;
    private final EmbeddingModel embeddings;
    private final SimpleKnowledge knowledge;
    private final int batchSize;
    private final Runnable afterMutation;
    private final java.util.function.DoubleUnaryOperator scoreMapper;

    public AgentScopeVectorIndex(VDBStoreBase backend, io.aigoodle.ai.embedding.EmbeddingModel embeddings) {
        this(backend, embeddings, 32);
    }

    public AgentScopeVectorIndex(
            VDBStoreBase backend, io.aigoodle.ai.embedding.EmbeddingModel embeddings, int batchSize) {
        this(backend, embeddings, batchSize, () -> {});
    }

    public AgentScopeVectorIndex(
            VDBStoreBase backend, io.aigoodle.ai.embedding.EmbeddingModel embeddings, Runnable afterMutation) {
        this(backend, embeddings, 32, afterMutation);
    }

    public AgentScopeVectorIndex(
            VDBStoreBase backend,
            io.aigoodle.ai.embedding.EmbeddingModel embeddings,
            int batchSize,
            Runnable afterMutation) {
        this(backend, embeddings, batchSize, afterMutation, java.util.function.DoubleUnaryOperator.identity());
    }

    public AgentScopeVectorIndex(
            VDBStoreBase backend,
            io.aigoodle.ai.embedding.EmbeddingModel embeddings,
            int batchSize,
            Runnable afterMutation,
            java.util.function.DoubleUnaryOperator scoreMapper) {
        this.scoreMapper = java.util.Objects.requireNonNull(scoreMapper);
        this.afterMutation = afterMutation;
        if (batchSize < 1) throw new IllegalArgumentException("Document batch size must be positive");
        this.batchSize = Math.min(32, batchSize);
        this.backend = backend;
        this.embeddings = checked(io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter.toSdk(embeddings));
        knowledge = SimpleKnowledge.builder()
                .embeddingModel(this.embeddings)
                .embeddingStore(backend)
                .build();
    }

    public VDBStoreBase nativeStore() {
        return backend;
    }

    public void add(List<IndexDocument> documents) {
        // Bound SDK's document embedding fan-out and do not embed disabled/non-indexed chunks.
        Flux.fromIterable(documents)
                .buffer(batchSize)
                .concatMap(batch -> knowledge.addDocuments(
                        batch.stream().map(AgentScopeDocuments::toSdk).toList()))
                .blockLast();
        if (!documents.isEmpty()) afterMutation.run();
    }

    public void delete(List<String> ids) {
        if (ids == null) return;
        Flux.fromIterable(ids).concatMap(backend::delete).blockLast();
        if (!ids.isEmpty()) afterMutation.run();
    }

    public List<IndexDocument> similaritySearch(VectorSearchRequest request) {
        VDBStoreBase filtered = new VDBStoreBase() {
            public Mono<Void> add(List<Document> documents) {
                return backend.add(documents);
            }

            public Mono<Boolean> delete(String id) {
                return backend.delete(id);
            }

            public Mono<List<Document>> search(SearchDocumentDto query) {
                return searchFiltered(query, request, query.getLimit());
            }
        };
        var engine = SimpleKnowledge.builder()
                .embeddingModel(embeddings)
                .embeddingStore(filtered)
                .build();
        var results = engine.retrieve(
                        request.query(),
                        RetrieveConfig.builder()
                                .limit(request.topK())
                                .scoreThreshold(request.similarityThreshold())
                                .build())
                .block();
        return results == null
                ? List.of()
                : results.stream().map(AgentScopeDocuments::fromSdk).toList();
    }

    private Mono<List<Document>> searchFiltered(SearchDocumentDto query, VectorSearchRequest request, int limit) {
        var next = SearchDocumentDto.builder()
                .queryEmbedding(query.getQueryEmbedding())
                .vectorName(query.getVectorName())
                .limit(limit)
                .scoreThreshold(query.getScoreThreshold())
                .build();
        return backend.search(next).flatMap(hits -> {
            var selected = hits.stream()
                    .map(doc -> {
                        var normalized = IndexDocument.builder()
                                .id(AgentScopeDocuments.fromSdk(doc).getId())
                                .text(doc.getMetadata().getContentText())
                                .metadata(doc.getPayload())
                                .score(doc.getScore() == null ? null : scoreMapper.applyAsDouble(doc.getScore()))
                                .build();
                        normalized.setEmbedding(doc.getEmbedding());
                        return AgentScopeDocuments.toSdk(normalized);
                    })
                    .filter(doc -> request.filter().test(AgentScopeDocuments.fromSdk(doc)))
                    .limit(request.topK())
                    .toList();
            if (selected.size() >= request.topK() || hits.size() < limit) return Mono.just(selected);
            if (limit > Integer.MAX_VALUE / 2)
                return Mono.error(new IllegalStateException("Vector filter exceeds backend retrieval limit"));
            // The same query vector is reused; stale generations cannot starve active-index results.
            return Mono.defer(() -> searchFiltered(query, request, Math.max(limit + 1, limit * 2)));
        });
    }

    private static EmbeddingModel checked(EmbeddingModel model) {
        return new EmbeddingModel() {
            public String getModelName() {
                return model.getModelName();
            }

            public int getDimensions() {
                return model.getDimensions();
            }

            public Mono<io.agentscope.core.embedding.EmbeddingResponse> embed(
                    io.agentscope.core.message.ContentBlock block) {
                return model.embed(block).map(response -> {
                    var vector = response.getEmbedding();
                    if (vector == null || vector.length != getDimensions())
                        throw new IllegalArgumentException("Embedding vector dimension mismatch");
                    for (double coordinate : vector)
                        if (!Double.isFinite(coordinate))
                            throw new IllegalArgumentException("Embedding vector contains a non-finite value");
                    return response;
                });
            }
        };
    }

    public void close() {
        if (backend instanceof AutoCloseable resource)
            try {
                resource.close();
            } catch (Exception error) {
                throw new IllegalStateException("Could not close vector index", error);
            }
    }
}
