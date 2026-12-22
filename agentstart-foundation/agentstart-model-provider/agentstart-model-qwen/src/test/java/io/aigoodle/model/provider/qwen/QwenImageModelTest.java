package io.aigoodle.model.provider.qwen;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;

class QwenImageModelTest {
    HttpServer server;
    Map<String, Object> submitted;
    String authorization;
    String path;
    int calls;
    int status = 200;
    long responseDelayMillis;
    String response =
            """
            {"output":{"choices":[{"message":{"content":[{"image":"https://images.example/result.png"}]}}]},
             "usage":{"width":2048,"height":2048,"image_count":1}}
            """;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls++;
            path = exchange.getRequestURI().getPath();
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
            exchange.getResponseHeaders().add("Location", "/must-not-follow");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    ModelEndpoint endpoint(String suffix) {
        return ModelEndpoint.builder()
                .providerName("qwen")
                .modelName("qwen-image-2.0")
                .modelType(ModelType.IMAGE)
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + suffix)
                .apiKey("test-qwen-key")
                .properties(Map.of("endpointId", "chat-endpoint-must-not-win"))
                .build();
    }

    @SuppressWarnings("unchecked")
    List<Map<String, String>> content() {
        var input = (Map<?, ?>) submitted.get("input");
        var message = (Map<?, ?>) ((List<?>) input.get("messages")).getFirst();
        assertEquals("user", message.get("role"));
        return (List<Map<String, String>>) message.get("content");
    }

    @Test
    void configurableTimeoutStaysOutOfProviderPayloadAndControlsTheHttpRequest() {
        var model = new QwenImageModel(endpoint("/api/v1"));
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
    void textToImageTranslatesChatBaseAndNormalizesResults() {
        var model = new QwenModelProvider().createImageModel(endpoint("/compatible-mode/v1/"));
        var result = model.generate("生成一个美女", List.of(), Map.of("size", "2K", "watermark", true, "seed", -1));
        assertEquals("/api/v1/services/aigc/multimodal-generation/generation", path);
        assertEquals("Bearer test-qwen-key", authorization);
        assertEquals("qwen-image-2.0", submitted.get("model"));
        assertEquals(List.of(Map.of("text", "生成一个美女")), content());
        assertEquals(Map.of("n", 1, "size", "2048*2048", "watermark", true), submitted.get("parameters"));
        assertEquals("https://images.example/result.png", result.get("imageUrl"));
        assertEquals(
                List.of(Map.of("url", "https://images.example/result.png", "size", "2048x2048")), result.get("images"));
        assertEquals(Map.of("width", 2048, "height", 2048, "image_count", 1), result.get("usage"));
        assertEquals(1, calls);
    }

    @Test
    void imageToImagePreservesOrderedUrlAndBase64References() {
        var model = new QwenImageModel(endpoint("/api/v1"));
        model.generate(
                "改成水彩画",
                List.of("https://files.example/a.png", "data:image/png;base64,YQ=="),
                Map.of("size", "1536x1024", "seed", 42, "watermark", false));
        assertEquals(
                List.of(
                        Map.of("image", "https://files.example/a.png"),
                        Map.of("image", "data:image/png;base64,YQ=="),
                        Map.of("text", "改成水彩画")),
                content());
        assertEquals(Map.of("n", 1, "size", "1536*1024", "seed", 42, "watermark", false), submitted.get("parameters"));
    }

    @Test
    void imageThreeUsesMultimodalInputForGenerationAndEditing() {
        var endpoint = endpoint("/compatible-mode/v1");
        endpoint.setModelName("qwen-image-3.0-pro");
        response =
                """
                {"output":{"choices":[{"message":{"content":[{"image":"https://images.example/3.png"}]}}]},
                 "usage":{"output_width":1536,"output_height":1024}}
                """;
        var model = new QwenImageModel(endpoint);
        var result = model.generate("海边", List.of(), Map.of("size", "1536x1024"));
        assertEquals("qwen-image-3.0-pro", submitted.get("model"));
        assertEquals(List.of(Map.of("text", "海边")), content());
        assertEquals(List.of(Map.of("url", "https://images.example/3.png", "size", "1536x1024")), result.get("images"));
        model.generate("改成海边", List.of("https://files.example/cat.png"), Map.of());
        assertEquals(List.of(Map.of("image", "https://files.example/cat.png"), Map.of("text", "改成海边")), content());
        assertEquals("/api/v1/services/aigc/multimodal-generation/generation", path);
    }

    @Test
    void supportsRootNativeAndGatewayBaseUrlsWithoutChangingRegionOrPrefix() {
        for (String suffix : List.of(
                "",
                "/api/v1/",
                "/gateway/compatible-mode/v1",
                "/api/v1/services/aigc/multimodal-generation/generation")) {
            new QwenImageModel(endpoint(suffix)).generate("cat", List.of(), Map.of());
            assertEquals(
                    (suffix.startsWith("/gateway") ? "/gateway" : "")
                            + "/api/v1/services/aigc/multimodal-generation/generation",
                    path);
            assertEquals(Map.of("n", 1), submitted.get("parameters"));
        }
    }

    @Test
    void normalizesOneKAndReturnsAllImages() {
        response =
                """
                {"output":{"choices":[{"message":{"content":[{"image":"https://images.example/1.png"},
                {"text":"description"},{"image":"https://images.example/2.png"}]}}]}}
                """;
        var result = new QwenImageModel(endpoint("")).generate("cat", List.of(), Map.of("size", "1K"));
        assertEquals(Map.of("n", 1, "size", "1024*1024"), submitted.get("parameters"));
        assertEquals(2, ((List<?>) result.get("images")).size());
        assertEquals(Map.of(), result.get("usage"));
    }

    @Test
    void rejectsUnsupportedParametersBeforeSubmittingPaidGeneration() {
        var model = new QwenImageModel(endpoint(""));
        for (String size : List.of("4K", "invalid", "256x256", "4096x4096"))
            assertThrows(IllegalArgumentException.class, () -> model.generate("cat", List.of(), Map.of("size", size)));
        assertThrows(
                IllegalArgumentException.class, () -> model.generate("cat", List.of("a", "b", "c", "d"), Map.of()));
        assertThrows(
                IllegalArgumentException.class, () -> model.generate("cat", List.of(), Map.of("seed", 2147483648L)));
        assertThrows(IllegalArgumentException.class, () -> model.generate("cat", List.of(), Map.of("seed", 1.5)));
        assertThrows(
                IllegalArgumentException.class, () -> model.generate("cat", List.of(), Map.of("watermark", "true")));
        assertThrows(IllegalArgumentException.class, () -> model.generate("cat", List.of(), Map.of("unknown", true)));
        assertEquals(0, calls);
    }

    @Test
    void rejectsHttpAndVendorErrorsWithoutLeakingBodiesOrRetrying() {
        var model = new QwenImageModel(endpoint(""));
        for (int httpStatus : List.of(401, 429, 500, 302)) {
            status = httpStatus;
            response = "test-qwen-key";
            var error = assertThrows(RuntimeException.class, () -> model.generate("cat", List.of(), Map.of()));
            assertTrue(error.getMessage().contains("HTTP " + httpStatus));
            assertFalse(error.getMessage().contains("test-qwen-key"));
        }
        assertEquals(4, calls);
        status = 200;
        response = "{\"code\":\"InvalidApiKey\",\"message\":\"test-qwen-key\"}";
        var error = assertThrows(RuntimeException.class, () -> model.generate("cat", List.of(), Map.of()));
        assertFalse(error.getMessage().contains("test-qwen-key"));
        response = "{}";
        assertThrows(RuntimeException.class, () -> model.generate("cat", List.of(), Map.of()));
    }

    @Test
    void rejectsMalformedAndOversizedResponses() {
        var model = new QwenImageModel(endpoint(""));
        for (String body : List.of("", "[]", "test-qwen-key", "x".repeat(1_048_577))) {
            response = body;
            var error = assertThrows(RuntimeException.class, () -> model.generate("cat", List.of(), Map.of()));
            assertFalse(error.getMessage().contains("test-qwen-key"));
        }
    }

    @Test
    void providerAdvertisesImagesAndRejectsIncorrectModels() {
        var provider = new QwenModelProvider();
        assertTrue(provider.supports(ModelType.IMAGE));
        assertTrue(provider.predefinedModels().stream()
                .anyMatch(
                        model -> model.getModel().equals("qwen-image-2.0") && model.getModelType() == ModelType.IMAGE));
        var endpoint = endpoint("");
        endpoint.setModelName("wan2.6-t2v");
        assertThrows(IllegalArgumentException.class, () -> provider.createImageModel(endpoint));
        endpoint.setModelName("qwen-image-2.0-pro-2026-03-03");
        assertNotNull(provider.createImageModel(endpoint));
        endpoint.setModelType(ModelType.VIDEO);
        assertThrows(IllegalArgumentException.class, () -> provider.createImageModel(endpoint));
    }
}
