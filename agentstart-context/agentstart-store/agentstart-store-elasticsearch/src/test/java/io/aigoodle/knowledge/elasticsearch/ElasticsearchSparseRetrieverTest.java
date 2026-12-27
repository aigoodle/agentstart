package io.aigoodle.knowledge.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import co.elastic.clients.transport.rest5_client.low_level.Request;
import co.elastic.clients.transport.rest5_client.low_level.Response;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.rag.api.PlannedQuery;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.junit.jupiter.api.Test;

class ElasticsearchSparseRetrieverTest {
    private final Rest5Client client = mock(Rest5Client.class);
    private final DatasetService datasets = mock(DatasetService.class);
    private final ElasticsearchSparseRetriever retriever =
            new ElasticsearchSparseRetriever(client, new ElasticsearchStoreProperties(), datasets);
    private final PlannedQuery query = new PlannedQuery("q0", "alpha", PlannedQuery.Type.ORIGINAL, 1, null);

    @Test
    void continuesPastInvisibleHitsIncludingARebuildingGenerationOnALegacyDataset() throws Exception {
        var dataset = new DatasetEntity();
        dataset.setId("ds");
        dataset.setTenantId("t");
        when(datasets.require("t", "ds")).thenReturn(dataset);
        var first = page(Map.of("source", "manual", "indexVersionId", "staged"));
        var next = page(Map.of("source", "other"), Map.of("source", "manual"));
        when(client.performRequest(any(Request.class))).thenReturn(first, next);
        var results = retriever.retrieve(query, request());
        assertThat(results).hasSize(1);
        assertThat(results.getFirst().metadata())
                .containsEntry("source", "manual")
                .doesNotContainKey("indexVersionId");
    }

    @Test
    void sparseOnlyQueryReportsSearchFailureInsteadOfFalseNegative() throws Exception {
        var dataset = new DatasetEntity();
        dataset.setId("ds");
        dataset.setTenantId("t");
        when(datasets.require("t", "ds")).thenReturn(dataset);
        when(client.performRequest(any(Request.class))).thenThrow(new IOException("offline"));
        assertThatThrownBy(() -> retriever.retrieve(query, request()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BM25");
    }

    private static RagRequest request() {
        var defaults = RagPolicy.defaults();
        var policy = new RagPolicy(
                defaults.queryPlanning(),
                new RagPolicy.Retrieval(List.of(RagPolicy.Channel.SPARSE), 1, 1, Map.of("source", "manual")),
                defaults.fusion(),
                defaults.rerank(),
                defaults.context(),
                defaults.budget());
        return new RagRequest("t", List.of("ds"), "alpha", null, policy, null);
    }

    @SafeVarargs
    private static Response page(Map<String, Object>... rows) {
        var response = mock(Response.class);
        var hits = java.util.Arrays.stream(rows)
                .map(row -> {
                    var payload = new java.util.LinkedHashMap<>(row);
                    payload.put("segmentId", "s");
                    payload.put("documentId", "doc");
                    return Map.of("_source", Map.of("content", "alpha", "payload", payload));
                })
                .toList();
        String data = JsonUtils.toJson(Map.of("hits", Map.of("hits", hits)));
        when(response.getEntity()).thenReturn(new StringEntity(data, ContentType.APPLICATION_JSON));
        return response;
    }
}
