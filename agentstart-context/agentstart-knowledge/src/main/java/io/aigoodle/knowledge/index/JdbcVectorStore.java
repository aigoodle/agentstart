package io.aigoodle.knowledge.index;

import io.agentscope.core.rag.model.Document;
import io.agentscope.core.rag.store.VDBStoreBase;
import io.agentscope.core.rag.store.dto.SearchDocumentDto;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.index.agentscope.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Relational persistence with AgentScope embedding/retrieval, retaining the existing vector table format. */
public class JdbcVectorStore extends AgentScopeVectorIndex {
    public JdbcVectorStore(JdbcTemplate jdbc, EmbeddingModel embedding, JdbcVectorStoreConfiguration config) {
        super(new JdbcBackend(jdbc, config), embedding);
    }

    public JdbcVectorStore(JdbcTemplate jdbc, EmbeddingModel embedding, String datasetId, String tableName) {
        this(jdbc, embedding, new JdbcVectorStoreConfiguration(datasetId, tableName));
    }

    private record JdbcBackend(JdbcTemplate jdbc, JdbcVectorStoreConfiguration config) implements VDBStoreBase {
        public Mono<Void> add(List<Document> documents) {
            return Mono.fromRunnable(() -> {
                        for (var document : documents) {
                            double[] vector = document.getEmbedding();
                            float[] floats = new float[vector.length];
                            for (int i = 0; i < vector.length; i++) floats[i] = (float) vector[i];
                            jdbc.update(
                                    "INSERT INTO " + config.tableName()
                                            + " (id, tenant_id, dataset_id, content, metadata_json, embedding) VALUES (?, ?, ?, ?, ?, ?)",
                                    document.getId(),
                                    config.tenantId(),
                                    config.datasetId(),
                                    document.getMetadata().getContentText(),
                                    JsonUtils.toJson(document.getPayload()),
                                    JdbcVectorCodec.encode(floats));
                        }
                    })
                    .subscribeOn(Schedulers.boundedElastic())
                    .then();
        }

        public Mono<Boolean> delete(String id) {
            return Mono.fromSupplier(() -> jdbc.update(
                                    "DELETE FROM " + config.tableName()
                                            + " WHERE tenant_id = ? AND dataset_id = ? AND id = ?",
                                    config.tenantId(),
                                    config.datasetId(),
                                    id)
                            > 0)
                    .subscribeOn(Schedulers.boundedElastic());
        }

        public Mono<List<Document>> search(SearchDocumentDto request) {
            return Mono.fromSupplier(() -> {
                        double[] vector = request.getQueryEmbedding();
                        float[] query = new float[vector.length];
                        for (int i = 0; i < vector.length; i++) query[i] = (float) vector[i];
                        List<Document> hits = new ArrayList<>();
                        jdbc.query(
                                "SELECT id, content, metadata_json, embedding FROM " + config.tableName()
                                        + " WHERE tenant_id = ? AND dataset_id = ?",
                                rs -> {
                                    var stored = JdbcVectorCodec.decode(rs.getString("embedding"));
                                    double score = VectorSimilarity.cosine(query, stored);
                                    if (request.getScoreThreshold() == null || score >= request.getScoreThreshold())
                                        hits.add(AgentScopeDocuments.toSdk(IndexDocument.builder()
                                                .id(rs.getString("id"))
                                                .text(rs.getString("content"))
                                                .metadata(JsonUtils.parseMap(rs.getString("metadata_json")))
                                                .score(score)
                                                .build()));
                                },
                                config.tenantId(),
                                config.datasetId());
                        hits.sort(Comparator.comparingDouble(doc -> -doc.getScore()));
                        return hits.size() > request.getLimit()
                                ? List.copyOf(hits.subList(0, request.getLimit()))
                                : hits;
                    })
                    .subscribeOn(Schedulers.boundedElastic());
        }
    }
}
