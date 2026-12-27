package io.aigoodle.server.sandbox;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class OpenSandboxSkillExecutorTest {
    @Test
    void onlySendsCodeAfterNetworkCheckAndAlwaysDeletes() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        var deleted = new AtomicInteger();
        var calls = new AtomicInteger();
        var mode = new AtomicReference<>("dns+nft");
        var stream = new AtomicReference<>(
                "data: {\"type\":\"stdout\",\"text\":\"ok\"}\n\ndata: {\"type\":\"execution_complete\"}\n\n");
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                String request = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
                String response;
                if (path.equals("/command")) {
                    assertNull(exchange.getRequestHeaders().getFirst("OPEN-SANDBOX-API-KEY"));
                    assertEquals("execd", exchange.getRequestHeaders().getFirst("X-EXECD-ACCESS-TOKEN"));
                    assertTrue(JsonUtils.readTree(request).path("argv").isArray());
                    assertEquals(65534, JsonUtils.readTree(request).path("uid").asInt());
                    calls.incrementAndGet();
                    response = stream.get();
                    exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                } else {
                    assertEquals("control", exchange.getRequestHeaders().getFirst("OPEN-SANDBOX-API-KEY"));
                    if (exchange.getRequestMethod().equals("DELETE")) deleted.incrementAndGet();
                    response = switch (path) {
                        case "/v1/sandboxes" -> {
                            assertTrue(request.contains("\"defaultAction\":\"deny\""));
                            yield "{\"id\":\"box\"}";
                        }
                        case "/v1/sandboxes/box" -> "{\"status\":{\"state\":\"Running\"}}";
                        case "/v1/sandboxes/box/networkpolicy" -> "{\"status\":\"ok\",\"mode\":\"deny_all\",\"enforcementMode\":\""
                                + mode.get() + "\",\"policy\":{\"defaultAction\":\"deny\",\"egress\":[]}}";
                        case "/v1/sandboxes/box/endpoints/44772" -> "{\"endpoint\":\"" + origin
                                + "\",\"headers\":{\"X-EXECD-ACCESS-TOKEN\":\"execd\"}}";
                        default -> throw new AssertionError(path);
                    };
                }
                byte[] body = response.getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var sandbox = new OpenSandboxSkillExecutor(origin, origin, "control", "python:test", false);
            assertEquals("ok", sandbox.execute("print('ok')", "").stdout());
            stream.set("data: {\"type\":\"stdout\",\"text\":\"partial\"}\n");
            assertThrows(PlatformException.class, () -> sandbox.execute("pass", ""));
            mode.set("dns");
            assertThrows(PlatformException.class, () -> sandbox.execute("pass", ""));
            assertEquals(2, calls.get());
            assertEquals(3, deleted.get());
            assertThrows(
                    IllegalStateException.class,
                    () -> new OpenSandboxSkillExecutor(origin, origin, "control", "python:test", true));
        } finally {
            server.stop(0);
        }
    }
}
