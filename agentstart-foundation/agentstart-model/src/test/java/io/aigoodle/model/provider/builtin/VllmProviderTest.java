package io.aigoodle.model.provider.builtin;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.VideoRequest;
import io.aigoodle.model.video.VideoResult;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VllmProviderTest {
    @Test
    void tracesGatewayJobsAndOnlyAcceptsKnownFailureFields() throws Exception {
        var header = new java.util.concurrent.atomic.AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/videos", exchange -> {
            try (exchange) {
                String body = switch (exchange.getRequestURI().getPath()) {
                    case "/v1/videos" -> {
                        header.set(exchange.getRequestHeaders().getFirst("X-AgentStart-Video-Task-Id"));
                        yield "{\"id\":\"video_001\"}";
                    }
                    case "/v1/videos/video_001" -> """
                            {"status":"failed","error":"video_gpu_out_of_memory","url":"https://private",
                             "diagnostic":{"stage":"model_start","requested_mib":54,"free_mib":104,
                                           "exit_code":1,"message":"private","prompt":"secret"}}
                            """;
                    default -> """
                            {"status":"failed","error":"https://secret.invalid","diagnostic":{"stage":"private"}}
                            """;
                };
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var endpoint = ModelEndpoint.builder().modelName("wan2.2-ti2v-5b").apiKey("local")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1").build();
            var model = (io.aigoodle.model.video.GatewayVideoModel) BuiltinModelProviders.vllm().createVideoModel(endpoint);
            String id = model.submit(new VideoRequest("private", Map.of()), "123456789");
            assertEquals("123456789", header.get());
            var failed = model.query(id);
            assertEquals(VideoResult.Status.FAILED, failed.status());
            assertEquals("video_gpu_out_of_memory", failed.errorCode());
            assertEquals("model_start", failed.diagnostic().stage());
            assertEquals(Map.of("requested_mib", 54, "free_mib", 104, "exit_code", 1), failed.diagnostic().metrics());
            assertNull(failed.videoUrl());
            var untrusted = model.query("video_002");
            assertEquals("video_generation_failed", untrusted.errorCode());
            assertNull(untrusted.diagnostic());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void localWanAcceptsInlineFirstFrameAndUsesAuthenticatedContentRoute(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var requestBody = new java.util.concurrent.atomic.AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/videos", exchange -> {
            try (exchange) {
                if (!"Bearer local".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                var path = exchange.getRequestURI().getPath();
                if (path.equals("/v1/videos"))
                    requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                String body = switch (path) {
                    case "/v1/videos" -> "{\"id\":\"video_1\"}";
                    case "/v1/videos/video_1/content" -> "0000ftypisom";
                    default -> "invalid content";
                };
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var endpoint = ModelEndpoint.builder().modelName("wan2.2-ti2v-5b").apiKey("local")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1").build();
            var model = (io.aigoodle.model.video.GatewayVideoModel) BuiltinModelProviders.vllm().createVideoModel(endpoint);
            var frame = "data:image/jpeg;base64,AQID";
            var id = model.submit(new VideoRequest("推进", Map.of("duration", 10, "img_url", frame)));
            var body = io.aigoodle.common.util.JsonUtils.parseMap(requestBody.get());
            assertEquals(frame, body.get("input_reference"));
            assertEquals(10, body.get("seconds"));
            assertTrue(model.operations().contains("IMAGE_TO_VIDEO"));
            var out = dir.resolve("result.mp4");
            model.download(id, out);
            assertEquals("0000ftypisom", java.nio.file.Files.readString(out));
            assertThrows(java.io.IOException.class, () -> model.download("invalid", out));
            assertThrows(IllegalArgumentException.class, () -> model.download("../other", out));
            assertThrows(io.aigoodle.model.video.VideoSubmissionRejectedException.class,
                    () -> model.submit(new VideoRequest("推进", Map.of("img_url", "https://example.org/f.jpg"))));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void localSpeechIsRestrictedToInlineWavAndLoopback() {
        var provider = BuiltinModelProviders.vllm();
        assertTrue(provider.supports(ModelType.TTS));
        var endpoint = ModelEndpoint.builder().modelType(ModelType.TTS).modelName("qwen3-tts")
                .apiKey("test").baseUrl("http://127.0.0.1:18001/v1").build();
        var speech = provider.createVideoNarrator(endpoint);
        assertInstanceOf(io.aigoodle.model.video.VideoNarrator.InlineWav.class, speech);
        assertEquals("Serena", speech.defaultVoice());
        assertEquals(9, speech.voices().size());
        assertThrows(IllegalArgumentException.class, () -> speech.synthesize("测试", "unsupported", 1));
        endpoint.setBaseUrl("https://example.org/v1");
        assertThrows(IllegalArgumentException.class, () -> provider.createVideoNarrator(endpoint));
    }

    @Test
    void generatesImageAndPollsGatewayVideoWithAuthentication() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/", exchange -> {
            try (exchange) {
                if (!"Bearer test".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                String result = switch (exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath()) {
                    case "POST /v1/images/generations" -> "{\"data\":[{\"b64_json\":\"YWJj\"}]}";
                    case "POST /v1/videos" -> "{\"id\":\"video_123\"}";
                    case "GET /v1/videos/video_123" -> "{\"status\":\"completed\",\"url\":\"https://example.org/file.mp4\"}";
                    default -> "{}";
                };
                byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var provider = BuiltinModelProviders.vllm();
            var endpoint = ModelEndpoint.builder().modelName("z-image-turbo").apiKey("test")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1").build();
            assertTrue(provider.supports(ModelType.IMAGE));
            assertTrue(provider.supports(ModelType.VIDEO));
            var image = provider.createImageModel(endpoint).generate("a cat", List.of(), Map.of());
            assertEquals("data:image/png;base64,YWJj", image.get("imageUrl"));
            endpoint.setModelName("wan2.1-t2v");
            var video = provider.createVideoModel(endpoint);
            var id = video.submit(new VideoRequest("a boat", Map.of()));
            assertEquals(VideoResult.Status.SUCCEEDED, video.query(id).status());
            assertThrows(IllegalArgumentException.class, () -> video.query("../other"));
        } finally {
            server.stop(0);
        }
    }
}
