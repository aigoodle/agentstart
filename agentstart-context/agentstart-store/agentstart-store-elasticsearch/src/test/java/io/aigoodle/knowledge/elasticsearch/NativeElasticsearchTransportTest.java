package io.aigoodle.knowledge.elasticsearch;

import static org.junit.jupiter.api.Assertions.*;

import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import io.agentscope.core.rag.store.ElasticsearchStore;
import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.ai.embedding.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class NativeElasticsearchTransportTest {
    @Test
    void sdkStoreWritesSearchesAndDeletesNativeDocumentsOverHttp() throws Exception {
        var stored = new AtomicReference<Map<String, Object>>();
        var storedId = new AtomicReference<String>();
        var paths = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath(), method = exchange.getRequestMethod();
            paths.add(method + " " + path);
            String input = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String index = path.substring(1).split("/")[0];
            String output = "{}";
            int status = 200;
            if (method.equals("HEAD")) {
                status = 404;
            } else if (method.equals("PUT")) {
                output = JsonUtils.toJson(Map.of("acknowledged", true, "shards_acknowledged", true, "index", index));
            } else if (path.endsWith("_bulk")) {
                var lines = input.lines().toList();
                var operation = JsonUtils.parseMap(lines.get(0));
                @SuppressWarnings("unchecked")
                var action = (Map<String, Object>) operation.get("index");
                storedId.set(String.valueOf(action.get("_id")));
                stored.set(JsonUtils.parseMap(lines.get(1)));
                output = JsonUtils.toJson(Map.of(
                        "took",
                        1,
                        "errors",
                        false,
                        "items",
                        List.of(Map.of("index", Map.of("_index", index, "_id", storedId.get(), "status", 201)))));
            } else if (path.endsWith("_search")) {
                var hits = stored.get() == null
                        ? List.of()
                        : List.of(
                                Map.of("_index", index, "_id", storedId.get(), "_score", 1.0, "_source", stored.get()));
                output = JsonUtils.toJson(Map.of(
                        "took",
                        1,
                        "timed_out",
                        false,
                        "_shards",
                        Map.of("total", 1, "successful", 1, "skipped", 0, "failed", 0),
                        "hits",
                        Map.of("total", Map.of("value", hits.size(), "relation", "eq"), "max_score", 1, "hits", hits)));
            } else if (method.equals("DELETE")) {
                assertTrue(path.endsWith("/vector-id"));
                stored.set(null);
                output = JsonUtils.toJson(Map.of(
                        "_index",
                        index,
                        "_id",
                        "vector-id",
                        "_version",
                        1,
                        "result",
                        "deleted",
                        "_shards",
                        Map.of("total", 1, "successful", 1, "failed", 0),
                        "_seq_no",
                        1,
                        "_primary_term",
                        1));
            }
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("X-Elastic-Product", "Elasticsearch");
            byte[] bytes = output.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, method.equals("HEAD") ? -1 : bytes.length);
            if (!method.equals("HEAD"))
                try (var out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            else exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        try (var client = Rest5Client.builder(java.net.URI.create(url)).build()) {
            var properties = new ElasticsearchStoreProperties();
            properties.setUris(List.of(url));
            var dataset = new DatasetEntity();
            dataset.setId("dataset");
            dataset.setTenantId("tenant");
            EmbeddingModel embeddings = new EmbeddingModel() {
                public String getModelName() {
                    return "offline";
                }

                public int getDimensions() {
                    return 2;
                }

                public Mono<EmbeddingResponse> embed(ContentBlock block) {
                    return Mono.just(new EmbeddingResponse(new double[] {1, 0}, null));
                }
            };
            try (var index = new ElasticsearchVectorStoreFactory(client, properties).create(dataset, embeddings)) {
                assertInstanceOf(ElasticsearchStore.class, index.nativeStore());
                index.add(List.of(IndexDocument.builder()
                        .id("vector-id")
                        .text("native content")
                        .metadata(Map.of("segmentId", "segment"))
                        .build()));
                var hits = index.similaritySearch(
                        VectorSearchRequest.builder().query("q").topK(1).build());
                assertEquals(1, hits.size());
                assertEquals("native content", hits.getFirst().getText());
                assertEquals("vector-id", hits.getFirst().getId());
                assertEquals("segment", hits.getFirst().getPayload().get("segmentId"));
                index.delete(List.of("vector-id"));
                assertNull(stored.get());
            }
            assertTrue(paths.stream().anyMatch(path -> path.endsWith("/_search")));
        } finally {
            server.stop(0);
        }
    }
}
