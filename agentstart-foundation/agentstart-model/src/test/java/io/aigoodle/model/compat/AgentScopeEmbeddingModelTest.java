package io.aigoodle.model.compat;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AgentScopeEmbeddingModelTest {
    @Test
    void nativeEmbeddingHttpPreservesVectorsOrderingAndReportedUsage() throws Exception {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            calls.incrementAndGet();
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(request.contains("\"dimensions\":2"));
            byte[] bytes =
                    "{\"object\":\"list\",\"data\":[{\"object\":\"embedding\",\"index\":0,\"embedding\":[0.25,0.75]}],\"model\":\"offline-embed\",\"usage\":{\"prompt_tokens\":4,\"total_tokens\":4}}"
                            .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            var provider = BuiltinModelProviders.custom();
            var endpoint = ModelEndpoint.builder()
                    .providerName("openai-compatible")
                    .modelName("offline-embed")
                    .modelType(ModelType.TEXT_EMBEDDING)
                    .apiKey("test-key")
                    .properties(Map.of("dimensions", 2))
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                    .build();
            var model = provider.createEmbeddingModel(endpoint);
            try {
                var first = model.embed("one").block();
                var second = model.embed("two").block();
                assertEquals(2, calls.get());
                assertArrayEquals(new double[] {0.25, 0.75}, first.getEmbedding());
                assertEquals(
                        8, first.getUsage().getInputTokens() + second.getUsage().getInputTokens());
            } finally {
                if (model instanceof AutoCloseable closeable) closeable.close();
            }
        } finally {
            server.stop(0);
        }
    }
}
