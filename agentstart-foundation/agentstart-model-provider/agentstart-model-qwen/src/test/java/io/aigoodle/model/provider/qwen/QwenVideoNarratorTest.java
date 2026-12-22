package io.aigoodle.model.provider.qwen;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.VideoRequest;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.sound.sampled.*;
import org.junit.jupiter.api.Test;

class QwenVideoNarratorTest {
    private static final String AUDIO =
            "https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com/test.wav?Signature=temporary";

    @Test
    void synthesizesViaSeparateEndpointAndSubmitsWavAsNativeWanInputOnly() throws Exception {
        List<Map<String, Object>> bodies = Collections.synchronizedList(new ArrayList<>());
        List<String> keys = Collections.synchronizedList(new ArrayList<>());
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/services/aigc/", exchange -> {
            bodies.add(
                    JsonUtils.parseMap(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            keys.add(exchange.getRequestHeaders().getFirst("Authorization"));
            String response =
                    switch (exchange.getRequestURI().getPath()) {
                        case "/api/v1/services/aigc/multimodal-generation/generation" -> JsonUtils.toJson(Map.of(
                                "output",
                                Map.of(
                                        "finish_reason",
                                        "stop",
                                        "audio",
                                        Map.of("url", AUDIO.replace("https:", "http:")))));
                        case "/api/v1/services/aigc/video-generation/video-synthesis" -> "{\"output\":{\"task_id\":\"wan-task\"}}";
                        default -> "{}";
                    };
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/compatible-mode/v1";
            var narrator = new QwenVideoNarrator(
                    ModelEndpoint.builder()
                            .modelName("qwen3-tts-flash")
                            .modelType(ModelType.TTS)
                            .baseUrl(baseUrl)
                            .apiKey("voice-key")
                            .build(),
                    url -> {
                        assertEquals(AUDIO, url.toString());
                        return 9.1;
                    });
            var audio = narrator.synthesize("一段口播", "Serena", 1.0);
            assertFalse(audio.toString().contains("temporary"));
            assertEquals(9.1, audio.seconds());
            var video = new WanVideoModel(ModelEndpoint.builder()
                    .modelName("wan2.6-i2v")
                    .baseUrl(baseUrl)
                    .apiKey("video-key")
                    .build());
            var request = new VideoRequest(
                    "人物说话", Map.of("img_url", "data:image/png;base64,AQ==", "audio_url", audio.url(), "duration", 10));
            assertFalse(request.toString().contains("Signature="));
            assertFalse(request.toString().contains("base64"));
            assertEquals("wan-task", video.submit(request));
            assertEquals(List.of("Bearer voice-key", "Bearer video-key"), keys);
            assertEquals("qwen3-tts-flash", bodies.getFirst().get("model"));
            var input = (Map<?, ?>) bodies.getFirst().get("input");
            assertEquals("一段口播", input.get("text"));
            assertEquals("Serena", input.get("voice"));
            assertFalse(input.containsKey("instructions"));
            var wanInput = (Map<?, ?>) bodies.getLast().get("input");
            assertEquals(AUDIO, wanInput.get("audio_url"));
            assertEquals("data:image/png;base64,AQ==", wanInput.get("img_url"));
            assertEquals(Map.of("duration", 10), bodies.getLast().get("parameters"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsUntrustedSourcesWithoutExposingSignatures() {
        for (String value : List.of(
                "http://localhost/test.wav",
                "file:///voice.wav",
                AUDIO.replace("aliyuncs.com", "aliyuncs.com.example.com"),
                AUDIO.replace("https://", "https://user@"),
                AUDIO.replace("test.wav", "test.mp3"),
                AUDIO.replace("test.wav", "test file.wav"))) {
            var error = assertThrows(IllegalArgumentException.class, () -> QwenVideoNarrator.trustedAudio(value));
            assertFalse(error.getMessage().contains("temporary"));
        }
    }

    @Test
    void measuresActualPcmFramesAndRejectsIncompleteAudio() throws Exception {
        var out = new ByteArrayOutputStream();
        var pcm = new AudioFormat(24000, 16, 1, true, false);
        var input = new ByteArrayInputStream(new byte[162000]);
        AudioSystem.write(new AudioInputStream(input, pcm, 81000), AudioFileFormat.Type.WAVE, out);
        var data = out.toByteArray();
        assertEquals(3.375, QwenVideoNarrator.wavDuration(data));
        assertThrows(
                IllegalArgumentException.class,
                () -> QwenVideoNarrator.wavDuration(Arrays.copyOf(data, data.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> QwenVideoNarrator.wavDuration(new byte[120]));
    }

    @Test
    void acceptsDashScopeStreamingHeaderAndUsesActualReceivedFrames() {
        var header = java.util.HexFormat.of().parseHex(
                "52494646bfffff7f57415645666d74201000000001000100c05d000080bb000002001000646174619bffff7f");
        byte[] wav = Arrays.copyOf(header, 238124);
        assertEquals(4.96, QwenVideoNarrator.wavDuration(wav));
        assertThrows(IllegalArgumentException.class, () -> QwenVideoNarrator.wavDuration(Arrays.copyOf(wav, 238123)));
        wav[40] = 0;
        assertThrows(IllegalArgumentException.class, () -> QwenVideoNarrator.wavDuration(wav));
    }
}
