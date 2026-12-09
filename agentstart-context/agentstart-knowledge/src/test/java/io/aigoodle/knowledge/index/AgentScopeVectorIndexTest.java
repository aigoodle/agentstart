package io.aigoodle.knowledge.index;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.core.rag.store.InMemoryStore;
import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.ai.embedding.*;
import io.aigoodle.knowledge.index.agentscope.AgentScopeVectorIndex;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import reactor.core.publisher.Mono;

class AgentScopeVectorIndexTest {
    static EmbeddingModel embeddings(AtomicInteger calls) {
        return new EmbeddingModel() {
            public String getModelName() {
                return "offline";
            }

            public int getDimensions() {
                return 2;
            }

            public Mono<EmbeddingResponse> embed(ContentBlock block) {
                return Mono.fromSupplier(() -> {
                    calls.incrementAndGet();
                    return new EmbeddingResponse(new double[] {1, 0}, null);
                });
            }
        };
    }

    @Test
    void backendScoresAreNormalizedBeforeTheConfiguredThresholdAndNeverMutateStoredHits() {
        var hit =
                IndexDocument.builder().id("vector").text("content").score(0.8).build();
        io.agentscope.core.rag.store.VDBStoreBase backend = new io.agentscope.core.rag.store.VDBStoreBase() {
            public Mono<Void> add(List<io.agentscope.core.rag.model.Document> docs) {
                return Mono.empty();
            }

            public Mono<Boolean> delete(String id) {
                return Mono.just(true);
            }

            public Mono<List<io.agentscope.core.rag.model.Document>> search(
                    io.agentscope.core.rag.store.dto.SearchDocumentDto query) {
                return Mono.just(List.of(io.aigoodle.knowledge.index.agentscope.AgentScopeDocuments.toSdk(hit)));
            }
        };
        var index = new AgentScopeVectorIndex(
                backend,
                embeddings(new AtomicInteger()),
                32,
                () -> {},
                score -> VectorScores.elasticsearch("cosine", score));
        assertTrue(index.similaritySearch(VectorSearchRequest.builder()
                        .query("q")
                        .topK(1)
                        .similarityThreshold(0.7)
                        .build())
                .isEmpty());
        var result = index.similaritySearch(VectorSearchRequest.builder()
                .query("q")
                .topK(1)
                .similarityThreshold(0.5)
                .build());
        assertEquals(0.6, result.getFirst().getScore(), 1e-9);
        assertEquals(0.8, hit.getScore());
        assertEquals(0.5, VectorScores.reciprocalDistance(1.0 / 1.5), 1e-9);
    }

    @Test
    void activeGenerationAndMetadataAreSelectedBeforeTopKWithoutEmbeddingTheQueryAgain() {
        var calls = new AtomicInteger();
        var nativeStore = InMemoryStore.builder().dimensions(2).build();
        var index = new AgentScopeVectorIndex(nativeStore, embeddings(calls));
        var docs = new ArrayList<IndexDocument>();
        for (int i = 0; i < 12; i++)
            docs.add(IndexDocument.builder()
                    .id("stale-" + i)
                    .text("old")
                    .metadata(Map.of("version", "old"))
                    .build());
        docs.add(IndexDocument.builder()
                .id("active")
                .text("current")
                .metadata(Map.of("version", "active", "group", "allowed"))
                .build());
        index.add(docs);
        var hits = index.similaritySearch(VectorSearchRequest.builder()
                .query("question")
                .topK(1)
                .filter(doc -> "active".equals(doc.getPayload().get("version"))
                        && "allowed".equals(doc.getPayload().get("group")))
                .build());
        assertEquals(1, hits.size());
        assertEquals("active", hits.getFirst().getId());
        assertEquals(
                14, calls.get(), "13 documents and one query; expanding the candidate pool reuses the query vector");
    }

    @Test
    void chunksKeepIndependentNativeDocIdsForSdkStoresThatDeleteByDocId() {
        var index = new AgentScopeVectorIndex(
                InMemoryStore.builder().dimensions(2).build(), embeddings(new AtomicInteger()));
        var a = IndexDocument.builder()
                .id("vector-a")
                .text("one")
                .metadata(Map.of("documentId", "same-source"))
                .build();
        var b = IndexDocument.builder()
                .id("vector-b")
                .text("two")
                .metadata(Map.of("documentId", "same-source"))
                .build();
        assertEquals(
                "vector-a",
                io.aigoodle.knowledge.index.agentscope.AgentScopeDocuments.toSdk(a)
                        .getMetadata()
                        .getDocId());
        assertEquals(
                "vector-b",
                io.aigoodle.knowledge.index.agentscope.AgentScopeDocuments.toSdk(b)
                        .getMetadata()
                        .getDocId());
        index.add(List.of(a, b));
        index.delete(List.of("vector-a"));
        assertEquals(
                List.of("vector-b"),
                index
                        .similaritySearch(
                                VectorSearchRequest.builder().query("q").topK(5).build())
                        .stream()
                        .map(IndexDocument::getId)
                        .toList());
    }

    @Test
    void jdbcReopenAndDeletionRemainScopedWhenTenantsHaveTheSameDatasetId() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:native-scoped-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute(
                "CREATE TABLE vectors (id varchar(64) PRIMARY KEY,tenant_id varchar(64),dataset_id varchar(64),content text,metadata_json text,embedding text)");
        var model = embeddings(new AtomicInteger());
        var a = new JdbcVectorStore(jdbc, model, new JdbcVectorStoreConfiguration("a", "same", "vectors"));
        var b = new JdbcVectorStore(jdbc, model, new JdbcVectorStoreConfiguration("b", "same", "vectors"));
        a.add(List.of(IndexDocument.builder().id("a-vector").text("a content").build()));
        b.add(List.of(IndexDocument.builder().id("b-vector").text("b content").build()));
        b.delete(List.of("a-vector"));
        var reopened = new JdbcVectorStore(jdbc, model, new JdbcVectorStoreConfiguration("a", "same", "vectors"));
        var query = VectorSearchRequest.builder().query("q").topK(10).build();
        assertEquals(
                List.of("a-vector"),
                reopened.similaritySearch(query).stream()
                        .map(IndexDocument::getId)
                        .toList());
        assertEquals(
                List.of("b-vector"),
                b.similaritySearch(query).stream().map(IndexDocument::getId).toList());
    }
}
