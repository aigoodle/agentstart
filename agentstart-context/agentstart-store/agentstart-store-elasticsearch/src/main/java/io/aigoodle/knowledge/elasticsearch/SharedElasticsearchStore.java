package io.aigoodle.knowledge.elasticsearch;

import co.elastic.clients.transport.rest5_client.low_level.*;
import io.agentscope.core.rag.model.Document;
import io.agentscope.core.rag.store.VDBStoreBase;
import io.agentscope.core.rag.store.dto.SearchDocumentDto;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.index.IndexDocument;
import io.aigoodle.knowledge.index.agentscope.AgentScopeDocuments;
import java.util.*;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** AgentScope VDB extension preserving shared-client API-key auth, failover URIs and configured metric. */
final class SharedElasticsearchStore implements VDBStoreBase {
    private final Rest5Client client;
    private final String index;
    private final int dimensions;

    SharedElasticsearchStore(Rest5Client client, String index, int dimensions, String similarity) {
        this.client = client;
        this.index = index;
        this.dimensions = dimensions;
        try {
            var head = new Request("HEAD", "/" + index);
            try {
                client.performRequest(head);
            } catch (ResponseException missing) {
                if (missing.getResponse().getStatusCode() != 404) throw missing;
                request(
                        "PUT",
                        "/" + index,
                        Map.of(
                                "mappings",
                                Map.of(
                                        "properties",
                                        Map.of(
                                                "content",
                                                Map.of("type", "text"),
                                                "payload",
                                                Map.of("type", "object"),
                                                "vector",
                                                Map.of(
                                                        "type",
                                                        "dense_vector",
                                                        "dims",
                                                        dimensions,
                                                        "index",
                                                        true,
                                                        "similarity",
                                                        similarity)))));
            }
        } catch (Exception error) {
            throw new IllegalStateException("Cannot initialize AgentScope Elasticsearch index", error);
        }
    }

    public Mono<Void> add(List<Document> documents) {
        return Mono.fromRunnable(() -> {
                    try {
                        StringBuilder bulk = new StringBuilder();
                        for (var doc : documents) {
                            if (doc.getEmbedding() == null || doc.getEmbedding().length != dimensions)
                                throw new IllegalArgumentException("Embedding dimension mismatch");
                            bulk.append(JsonUtils.toJson(Map.of("index", Map.of("_index", index, "_id", doc.getId()))))
                                    .append('\n');
                            bulk.append(JsonUtils.toJson(Map.of(
                                            "content",
                                            doc.getMetadata().getContentText(),
                                            "payload",
                                            doc.getPayload(),
                                            "vector",
                                            doc.getEmbedding())))
                                    .append('\n');
                        }
                        var http = new Request("POST", "/_bulk");
                        http.addParameter("refresh", "wait_for");
                        http.setJsonEntity(bulk.toString());
                        var body = JsonUtils.readTree(
                                EntityUtils.toString(client.performRequest(http).getEntity()));
                        if (body.path("errors").asBoolean())
                            throw new IllegalStateException("Elasticsearch rejected one or more vector writes");
                    } catch (Exception error) {
                        throw new IllegalStateException("Elasticsearch vector write failed", error);
                    }
                })
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    public Mono<Boolean> delete(String id) {
        return Mono.fromCallable(() -> {
                    var request = new Request("DELETE", "/" + index + "/_doc/" + id);
                    request.addParameter("refresh", "wait_for");
                    try {
                        client.performRequest(request);
                        return true;
                    } catch (ResponseException error) {
                        if (error.getResponse().getStatusCode() == 404) return false;
                        throw error;
                    }
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<List<Document>> search(SearchDocumentDto query) {
        return Mono.fromCallable(() -> {
                    var response = request(
                            "POST",
                            "/" + index + "/_search",
                            Map.of(
                                    "size",
                                    query.getLimit(),
                                    "knn",
                                    Map.of(
                                            "field",
                                            "vector",
                                            "query_vector",
                                            query.getQueryEmbedding(),
                                            "k",
                                            query.getLimit(),
                                            "num_candidates",
                                            Math.min(10000, Math.max(query.getLimit(), query.getLimit() * 10)))));
                    List<Document> hits = new ArrayList<>();
                    for (var hit : JsonUtils.readTree(response).path("hits").path("hits")) {
                        var source = hit.path("_source");
                        @SuppressWarnings("unchecked")
                        Map<String, Object> payload = JsonUtils.convert(source.path("payload"), Map.class);
                        hits.add(AgentScopeDocuments.toSdk(IndexDocument.builder()
                                .id(hit.path("_id").asText())
                                .text(source.path("content").asText())
                                .metadata(payload)
                                .score(hit.path("_score").asDouble())
                                .build()));
                    }
                    return hits;
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private String request(String method, String path, Object body) throws Exception {
        var request = new Request(method, path);
        request.setJsonEntity(JsonUtils.toJson(body));
        return EntityUtils.toString(client.performRequest(request).getEntity());
    }
}
