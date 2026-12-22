package io.aigoodle.model.provider.qwen;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;

class WanVideoModelTest {
    HttpServer server;
    WanVideoModel model;
    AtomicReference<Map<String, Object>> body = new AtomicReference<>();
    AtomicReference<String> response = new AtomicReference<>("{\"output\":{\"task_id\":\"wan-task\"}}");
    int httpStatus = 200;
    AtomicReference<String> async = new AtomicReference<>();
    List<String> calls = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/", exchange -> {
            calls.add(
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            async.set(exchange.getRequestHeaders().getFirst("X-DashScope-Async"));
            var text = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!text.isBlank()) body.set(JsonUtils.parseMap(text));
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(httpStatus, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        model = new WanVideoModel(ModelEndpoint.builder()
                .modelName("wan2.6-t2v")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/compatible-mode/v1")
                .apiKey("test-key")
                .build());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void translatesSharedQwenEndpointToNativeAsyncVideoProtocol() {
        assertEquals(
                "wan-task", model.submit(new VideoRequest("A sunrise", Map.of("size", "1280*720", "duration", 5))));
        assertEquals("enable", async.get());
        assertEquals("wan2.6-t2v", body.get().get("model"));
        assertEquals(Map.of("prompt", "A sunrise"), body.get().get("input"));
        assertEquals(List.of("POST /api/v1/services/aigc/video-generation/video-synthesis"), calls);
    }

    @Test
    void mapsSuccessAndDoesNotInventCancellationEndpoint() {
        response.set("{\"output\":{\"task_status\":\"RUNNING\"}}");
        assertFalse(model.cancel("wan-task"));
        assertTrue(calls.isEmpty());
        response.set("{\"output\":{\"task_status\":\"SUCCEEDED\",\"video_url\":\"https://media.example/video.mp4\"}}");
        assertEquals(VideoResult.Status.SUCCEEDED, model.query("wan-task").status());
    }

    @Test
    void mapsQueuedRunningFailureAndSuccessUsage() {
        for (var state : Map.of(
                        "PENDING",
                        VideoResult.Status.QUEUED,
                        "RUNNING",
                        VideoResult.Status.RUNNING,
                        "FAILED",
                        VideoResult.Status.FAILED,
                        "CANCELED",
                        VideoResult.Status.CANCELLED,
                        "UNKNOWN",
                        VideoResult.Status.EXPIRED)
                .entrySet()) {
            response.set("{\"output\":{\"task_status\":\"" + state.getKey() + "\",\"code\":\"TestFailure\"}}");
            var result = model.query("wan-task");
            assertEquals(state.getValue(), result.status());
            assertEquals("TestFailure", result.errorCode());
        }
        response.set(
                "{\"output\":{\"task_status\":\"SUCCEEDED\",\"video_url\":\"https://media.example/v.mp4\"},\"usage\":{\"duration\":5}}");
        assertEquals(Map.of("duration", 5), model.query("wan-task").usage());
    }

    @Test
    void distinguishesRejectedSubmissionsFromUncertainServerFailures() {
        httpStatus = 401;
        response.set("secret-error-body");
        var rejected = assertThrows(
                VideoSubmissionRejectedException.class, () -> model.submit(new VideoRequest("cat", Map.of())));
        assertEquals("video_http_401", rejected.getCode());
        assertFalse(rejected.getMessage().contains("secret-error-body"));
        httpStatus = 500;
        var uncertain = assertThrows(
                io.aigoodle.common.exception.PlatformException.class,
                () -> model.submit(new VideoRequest("cat", Map.of())));
        assertFalse(uncertain instanceof VideoSubmissionRejectedException);
        httpStatus = 200;
        response.set("{\"code\":\"InvalidParameter\",\"message\":\"secret-error-body\"}");
        assertThrows(VideoSubmissionRejectedException.class, () -> model.submit(new VideoRequest("cat", Map.of())));
        assertEquals(3, calls.size());
    }

    @Test
    void rejectsMissingTaskIdAndChatModels() {
        response.set("{}");
        assertThrows(IllegalStateException.class, () -> model.submit(new VideoRequest("sunrise", Map.of())));
        assertThrows(
                IllegalArgumentException.class,
                () -> new WanVideoModel(
                        ModelEndpoint.builder().modelName("qwen-plus").build()));
    }

    @Test
    void imageToVideoMovesFirstFrameAndNegativePromptIntoNativeInput() {
        var imageModel = new WanVideoModel(ModelEndpoint.builder()
                .modelName("wan2.6-i2v")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("test-key")
                .build());
        assertEquals(
                "wan-task",
                imageModel.submit(new VideoRequest(
                        "缓慢推镜",
                        Map.of(
                                "img_url",
                                "https://media.example/first-frame.png",
                                "negative_prompt",
                                "模糊",
                                "resolution",
                                "720P",
                                "duration",
                                5))));
        assertEquals(
                Map.of("prompt", "缓慢推镜", "img_url", "https://media.example/first-frame.png", "negative_prompt", "模糊"),
                body.get().get("input"));
        assertEquals(Map.of("resolution", "720P", "duration", 5), body.get().get("parameters"));
        assertEquals(List.of("img_url"), imageModel.parameterSchema().get("required"));
        assertEquals(List.of("IMAGE_TO_VIDEO"), imageModel.operations());
        assertEquals(List.of("TEXT_TO_VIDEO"), model.operations());
    }

    @Test
    void flashEnablesNativeAudioButCannotReceiveSynthesizedAudio() {
        var flash = new WanVideoModel(ModelEndpoint.builder().modelName("wan2.6-i2v-flash")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).apiKey("test-key").build());
        assertEquals(DigitalHumanCapabilities.NONE, model.digitalHuman());
        assertEquals(new DigitalHumanCapabilities(true, false, 3, 15), flash.digitalHuman());
        var options = new HashMap<String, Object>();
        options.put("img_url", "data:image/png;base64,AQID");
        options.put("audio", false);
        flash.configureDigitalHuman(options, true);
        flash.submit(new VideoRequest("说话", options));
        assertEquals(true, ((Map<?, ?>) body.get().get("parameters")).get("audio"));
        assertFalse(((Map<?, ?>) body.get().get("input")).containsKey("audio_url"));
    }

    @Test
    void refusesMissingOrUnsafeFirstFramesWithoutSubmittingATask() {
        var imageModel = new WanVideoModel(ModelEndpoint.builder()
                .modelName("wan2.6-i2v-flash")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("test-key")
                .build());
        assertThrows(IllegalArgumentException.class, () -> imageModel.submit(new VideoRequest("move", Map.of())));
        assertThrows(
                IllegalArgumentException.class,
                () -> imageModel.submit(new VideoRequest("move", Map.of("img_url", "blob:browser-only"))));
        assertThrows(
                IllegalArgumentException.class,
                () -> model.submit(new VideoRequest("move", Map.of("img_url", "https://media.example/frame.png"))));
        assertTrue(calls.isEmpty());
    }
}
