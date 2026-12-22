package io.aigoodle.model.provider.volcengine;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.ModelEndpoint;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;

class SeedreamImageModelTest {
    HttpServer server;
    SeedreamImageModel model;
    Map<String, Object> submitted;
    String authorization;
    int status = 200;
    long responseDelayMillis;
    String response = "{\"data\":[{\"url\":\"https://images.example/cat.png\"}],\"usage\":{\"generated_images\":1}}";

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/images/generations", exchange -> {
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            submitted =
                    JsonUtils.parseMap(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (responseDelayMillis > 0) {
                try {
                    Thread.sleep(responseDelayMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        model = new SeedreamImageModel(ModelEndpoint.builder()
                .modelName("doubao-seedream-4-5-251128")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v3")
                .apiKey("secret-image-key")
                .properties(Map.of("endpointId", "ep-chat-must-not-win"))
                .build());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void configurableTimeoutStaysOutOfProviderPayloadAndControlsTheHttpRequest() {

        model.generate("cat", List.of(), Map.of("timeoutSeconds", 600));
        assertFalse(submitted.containsKey("timeoutSeconds"));
        if (submitted.get("parameters") instanceof Map<?, ?> options)
            assertFalse(options.containsKey("timeoutSeconds"));
        responseDelayMillis = 1600;
        var error = assertThrows(
                io.aigoodle.common.exception.PlatformException.class,
                () -> model.generate("cat", List.of(), Map.of("timeoutSeconds", 1)));
        assertEquals("image_timeout", error.getCode());
        assertTrue(error.getMessage().contains("1 秒"));
    }

    @Test
    void textToImageUsesSelectedModelAndNormalizesOutput() {
        var result = model.generate("A cat", List.of(), Map.of("size", "2K", "watermark", false));
        assertEquals("doubao-seedream-4-5-251128", submitted.get("model"));
        assertEquals("Bearer secret-image-key", authorization);
        assertFalse(submitted.containsKey("image"));
        assertEquals(false, submitted.get("stream"));
        assertEquals("https://images.example/cat.png", result.get("imageUrl"));
        assertEquals(Map.of("generated_images", 1), result.get("usage"));
    }

    @Test
    void supportsSingleAndMultipleReferenceImages() {
        model.generate("Watercolor", List.of("https://files.example/cat.png"), Map.of());
        assertEquals("https://files.example/cat.png", submitted.get("image"));
        var images = List.of("https://files.example/a.png", "https://files.example/b.png");
        model.generate("Combine", images, Map.of("seed", 42));
        assertEquals(images, submitted.get("image"));
        assertEquals(42, submitted.get("seed"));
    }

    @Test
    void failsWithoutReturningVendorErrorBodyOrCredentials() {
        status = 401;
        response = "secret-image-key";
        var error = assertThrows(RuntimeException.class, () -> model.generate("cat", List.of(), Map.of()));
        assertFalse(error.getMessage().contains("secret-image-key"));
    }

    @Test
    void rejectsEmptyOutputAndInvalidSize() {
        response = "{\"data\":[]}";
        assertThrows(RuntimeException.class, () -> model.generate("cat", List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> model.generate("cat", List.of(), Map.of("size", "invalid")));
    }
}
