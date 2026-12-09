package io.aigoodle.model.provider.volcengine;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.runtime.ModelInstanceFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class VolcengineArkTransportTest {
    @Test
    void nativeAndLegacyCallersShareOneProviderClientAndPreserveArkRoutingAndSettings() throws Exception {
        var requests = new CopyOnWriteArrayList<Map<String, Object>>();
        var authHeaders = new CopyOnWriteArrayList<String>();
        var server = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/chat/completions", exchange -> {
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            requests.add(
                    JsonUtils.parseMap(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            String sse =
                    "data: {\"id\":\"ark-offline\",\"object\":\"chat.completion.chunk\",\"model\":\"ep-offline\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"pong\"},\"finish_reason\":\"stop\"}]}\n\n"
                            + "data: {\"id\":\"ark-offline\",\"object\":\"chat.completion.chunk\",\"model\":\"ep-offline\",\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":3,\"total_tokens\":15}}\n\ndata: [DONE]\n\n";
            byte[] body = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try (var factory =
                new ModelInstanceFactory(new ModelProviderRegistry(List.of(new VolcengineArkModelProvider())))) {
            var endpoint = ModelEndpoint.builder()
                    .id("ark")
                    .tenantId("tenant-a")
                    .providerName("volcengine")
                    .modelName("catalog-display-name")
                    .modelType(ModelType.LLM)
                    .apiKey("offline-key")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3")
                    .properties(Map.of(
                            "endpointId",
                            "ep-offline",
                            "temperature",
                            0.2,
                            "max_tokens",
                            256,
                            "thinkingMode",
                            "disabled"))
                    .build();
            var instance = factory.getOrCreate(endpoint);
            assertSame(instance, factory.getOrCreate(endpoint));
            assertEquals("ep-offline", instance.getChatModel().getModelName());
            var chunks = instance.getChatModel().stream(
                            List.of(ChatMessage.builder()
                                    .role(MessageRole.USER)
                                    .textContent("ping")
                                    .build()),
                            List.of(),
                            null)
                    .collectList()
                    .block();
            assertTrue(chunks.stream()
                    .flatMap(c -> c.getContent().stream())
                    .filter(TextBlock.class::isInstance)
                    .map(TextBlock.class::cast)
                    .anyMatch(t -> "pong".equals(t.getText())));
            assertTrue(chunks.stream()
                    .anyMatch(c -> c.getUsage() != null && c.getUsage().getTotalTokens() == 15));
            assertEquals(
                    "pong",
                    instance.getChatClient().prompt().user("ping").call().content());
            assertEquals(
                    "pong",
                    instance.getChatClient()
                            .prompt()
                            .user("override")
                            .options(io.aigoodle.model.options.ChatOptionsFactory.buildFromSettings(
                                    "volcengine",
                                    "catalog-display-name",
                                    Map.of("temperature", 0.8, "thinkingMode", "enabled")))
                            .call()
                            .content());
            assertEquals(3, requests.size());
            assertEquals(List.of("Bearer offline-key", "Bearer offline-key", "Bearer offline-key"), authHeaders);
            for (var request : requests.subList(0, 2)) {
                assertEquals("ep-offline", request.get("model"));
                assertEquals(0.2, ((Number) request.get("temperature")).doubleValue());
                assertEquals(256, ((Number) request.get("max_tokens")).intValue());
                assertEquals(Map.of("type", "disabled"), request.get("thinking"));
            }
            assertEquals(0.8, ((Number) requests.getLast().get("temperature")).doubleValue());
            assertEquals(Map.of("type", "enabled"), requests.getLast().get("thinking"));
            assertEquals("ep-offline", requests.getLast().get("model"));
        } finally {
            server.stop(0);
        }
    }
}
