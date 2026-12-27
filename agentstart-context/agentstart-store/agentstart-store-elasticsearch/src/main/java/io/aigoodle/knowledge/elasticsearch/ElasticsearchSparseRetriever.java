package io.aigoodle.knowledge.elasticsearch;

import co.elastic.clients.transport.rest5_client.low_level.Request;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.rag.api.PlannedQuery;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.api.RetrievalCandidate;
import io.aigoodle.rag.spi.Retriever;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.apache.hc.core5.http.io.entity.EntityUtils;

/** Elasticsearch-native BM25 recall over the same documents used by the vector store. */
public final class ElasticsearchSparseRetriever implements Retriever {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ElasticsearchSparseRetriever.class);
    private static final int MAX_RESULT_WINDOW = 10_000;
    private final Rest5Client client;
    private final ElasticsearchStoreProperties properties;
    private final DatasetService datasetService;

    public ElasticsearchSparseRetriever(
            Rest5Client client, ElasticsearchStoreProperties properties, DatasetService datasetService) {
        this.client = client;
        this.properties = properties;
        this.datasetService = datasetService;
    }

    @Override
    public String getName() {
        return "elasticsearch-bm25";
    }

    @Override
    public RagPolicy.Channel getChannel() {
        return RagPolicy.Channel.SPARSE;
    }

    @Override
    public List<RetrievalCandidate> retrieve(PlannedQuery query, RagRequest request) {
        List<RetrievalCandidate> result = new ArrayList<>();
        for (String datasetId : request.datasetIds()) {
            DatasetEntity dataset = datasetService.require(request.tenantId(), datasetId);
            result.addAll(search(dataset, query, request));
        }
        return result;
    }

    private List<RetrievalCandidate> search(DatasetEntity dataset, PlannedQuery query, RagRequest request) {
        int limit = Math.max(1, request.policy().retrieval().candidateLimitPerQuery());
        String path = "/" + ElasticsearchVectorStoreFactory.indexName(dataset, properties) + "/_search";
        // SDK stores may encode the payload as a string. Page through ranked hits until enough visible rows survive.
        int pageSize = Math.min(limit, 500);
        List<RetrievalCandidate> result = new ArrayList<>();
        try {
            for (int offset = 0; offset < MAX_RESULT_WINDOW; ) {
                int size = Math.min(pageSize, MAX_RESULT_WINDOW - offset);
                Request http = new Request("POST", path);
                http.setJsonEntity(JsonUtils.toJson(Map.of(
                        "from",
                        offset,
                        "size",
                        size,
                        "_source",
                        List.of("content", "payload"),
                        "query",
                        Map.of("match", Map.of("content", Map.of("query", query.query(), "operator", "or"))))));
                String json = EntityUtils.toString(client.performRequest(http).getEntity());
                JsonNode response = JsonUtils.readTree(json);
                JsonNode hits = response.path("hits").path("hits");
                if (!hits.isArray()
                        || response.path("timed_out").asBoolean()
                        || response.path("_shards").path("failed").asInt() > 0) {
                    throw new IllegalStateException("Elasticsearch returned incomplete search results");
                }
                for (JsonNode hit : hits) {
                    JsonNode source = hit.path("_source");
                    JsonNode payload = source.path("payload");
                    if (payload.isTextual()) payload = JsonUtils.readTree(payload.asText());
                    Map<String, Object> metadata = objectMap(payload);
                    if (!matches(metadata, request.metadataFilter())) continue;
                    if (!Objects.equals(dataset.getActiveIndexVersionId(), string(metadata.get("indexVersionId"))))
                        continue;
                    if (metadata.get("segmentId") == null || metadata.get("documentId") == null) continue;
                    result.add(new RetrievalCandidate(
                            dataset.getId(),
                            string(metadata.get("documentId")),
                            string(metadata.get("segmentId")),
                            integer(metadata.get("position")),
                            contentText(source.path("content").asText()),
                            string(metadata.get("parentContent")),
                            hit.path("_score").asDouble(),
                            getChannel(),
                            query.id(),
                            metadata));
                    if (result.size() == limit) return result;
                }
                if (hits.size() < size) return result;
                offset += size;
                pageSize = Math.min(500, pageSize * 2);
            }
            log.warn("Sparse retrieval reached the Elasticsearch result window for dataset {}", dataset.getId());
            return result;
        } catch (Exception error) {
            if (!request.policy().retrieval().channels().contains(RagPolicy.Channel.VECTOR))
                throw new IllegalStateException("Elasticsearch BM25 retrieval failed", error);
            log.warn("Elasticsearch BM25 failed for dataset {}, using dense retrieval", dataset.getId(), error);
            return List.of();
        }
    }

    private static String contentText(String content) {
        try {
            var value = JsonUtils.readTree(content);
            if (value.has("text")) return value.path("text").asText();
        } catch (RuntimeException ignored) {
        }
        return content;
    }

    private static Map<String, Object> objectMap(JsonNode node) {
        Map<String, Object> value = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        fields.forEachRemaining(entry -> value.put(entry.getKey(), JsonUtils.convert(entry.getValue(), Object.class)));
        return value;
    }

    private static boolean matches(Map<String, Object> actual, Map<String, Object> expected) {
        return expected == null
                || expected.entrySet().stream()
                        .allMatch(e -> actual.get(e.getKey()) != null
                                && e.getValue()
                                        .toString()
                                        .equals(actual.get(e.getKey()).toString()));
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Integer integer(Object value) {
        if (value instanceof Number number) return number.intValue();
        try {
            return value == null ? null : Integer.valueOf(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
