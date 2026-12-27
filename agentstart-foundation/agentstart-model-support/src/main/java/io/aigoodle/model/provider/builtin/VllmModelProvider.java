package io.aigoodle.model.provider.builtin;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.image.ImageModel;
import io.aigoodle.model.image.ImageModelTimeout;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.PredefinedModel;
import io.aigoodle.model.video.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** OpenAI chat and embeddings plus the local Omni gateway's generation APIs. */
final class VllmModelProvider extends OpenAiCompatibleModelProvider {
    private static final String URL = "http://127.0.0.1:18001/v1";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    VllmModelProvider() {
        super(
                "vllm",
                "vLLM / Omni",
                URL,
                List.of(
                        PredefinedModel.builder()
                                .model("qwen3-embedding")
                                .modelType(ModelType.TEXT_EMBEDDING)
                                .dimensions(1024)
                                .build(),
                        PredefinedModel.builder()
                                .model("qwen3-tts")
                                .modelType(ModelType.TTS)
                                .build(),
                        PredefinedModel.builder()
                                .model("z-image-turbo")
                                .modelType(ModelType.IMAGE)
                                .build(),
                        PredefinedModel.builder()
                                .model("minimax-h3")
                                .modelType(ModelType.VIDEO)
                                .build(),
                        PredefinedModel.builder()
                                .model("wan2.1-t2v")
                                .modelType(ModelType.VIDEO)
                                .build(),
                        PredefinedModel.builder()
                                .model("wan2.2-ti2v-5b")
                                .modelType(ModelType.VIDEO)
                                .build()),
                false);
    }

    @Override
    public Set<ModelType> supportedModelTypes() {
        return Set.of(ModelType.LLM, ModelType.TEXT_EMBEDDING, ModelType.IMAGE, ModelType.VIDEO, ModelType.TTS);
    }

    @Override
    public io.aigoodle.model.speech.SpeechModel createSpeechModel(ModelEndpoint endpoint) {
        return narrator(endpoint);
    }

    @Override
    public VideoNarrator createVideoNarrator(ModelEndpoint endpoint) {
        return narrator(endpoint);
    }

    private VllmNarrator narrator(ModelEndpoint endpoint) {
        if (!"qwen3-tts".equals(endpoint.getModelName()) || endpoint.getModelType() != ModelType.TTS)
            throw new IllegalArgumentException("请选择 qwen3-tts 配音模型");
        requireApiKey(endpoint);
        return new VllmNarrator(HTTP, endpoint.resolveBaseUrl(URL), endpoint.getApiKey());
    }

    @Override
    public ImageModel createImageModel(ModelEndpoint endpoint) {
        return (prompt, images, parameters) -> {
            if (!images.isEmpty()) throw new IllegalArgumentException("当前本地模型仅支持文生图");
            String size = String.valueOf(parameters.getOrDefault("size", "512x512"));
            var body = Map.of(
                    "model", endpoint.getModelName(), "prompt", prompt, "size", size, "response_format", "b64_json");
            var request = HttpRequest.newBuilder(
                            URI.create(endpoint.resolveBaseUrl(URL).replaceAll("/+$", "") + "/images/generations"))
                    .timeout(ImageModelTimeout.resolve(parameters))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)));
            if (endpoint.getApiKey() != null && !endpoint.getApiKey().isBlank())
                request.header("Authorization", "Bearer " + endpoint.getApiKey());
            try {
                var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
                try (var stream = response.body()) {
                    if (response.statusCode() != 200)
                        throw new IllegalStateException("Image HTTP " + response.statusCode());
                    byte[] bytes = stream.readNBytes(16_777_217);
                    if (bytes.length > 16_777_216) throw new IllegalStateException("Image response too large");
                    String encoded = JsonUtils.readTree(new String(bytes, StandardCharsets.UTF_8))
                            .path("data")
                            .path(0)
                            .path("b64_json")
                            .asText("");
                    if (encoded.isBlank()) throw new IllegalStateException("Missing generated image");
                    String url = "data:image/png;base64," + encoded;
                    return Map.of(
                            "images", List.of(Map.of("url", url, "size", size)), "imageUrl", url, "usage", Map.of());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Image generation interrupted", e);
            } catch (IOException e) {
                throw new IllegalStateException("Image generation status unknown", e);
            }
        };
    }

    @Override
    public VideoModel createVideoModel(ModelEndpoint endpoint) {
        var transport = new VideoHttpTransport(endpoint.resolveBaseUrl(URL), endpoint.getApiKey());
        boolean ti2v = "wan2.2-ti2v-5b".equals(endpoint.getModelName());
        return new GatewayVideoModel() {
            @Override
            public List<String> operations() {
                return ti2v ? List.of("TEXT_TO_VIDEO", "IMAGE_TO_VIDEO") : List.of("TEXT_TO_VIDEO");
            }

            @Override
            public void download(String id, java.nio.file.Path target) throws IOException {
                transport.downloadVideo(id, target);
            }

            public String submit(VideoRequest request) {
                return submit(request, null);
            }

            @Override
            public String submit(VideoRequest request, String taskId) {
                var options = request.parameters();
                var body = new java.util.LinkedHashMap<String, Object>();
                body.put("model", endpoint.getModelName());
                body.put("prompt", request.prompt());
                body.put("seconds", options.getOrDefault("duration", ti2v ? 5 : 2));
                body.put("size", options.getOrDefault("size", ti2v ? "576x320" : "480x320"));
                if (options.containsKey("img_url")) {
                    if (!ti2v
                            || !(options.get("img_url") instanceof String image)
                            || !image.startsWith("data:image/")
                            || !image.contains(";base64,"))
                        throw new VideoSubmissionRejectedException("local_first_frame_required");
                    body.put("input_reference", image);
                }
                Map<String, String> headers = taskId != null && taskId.matches("[0-9]{1,32}")
                        ? Map.of("X-AgentStart-Video-Task-Id", taskId)
                        : Map.of();
                return VideoHttpTransport.taskId(
                        (String) transport.call("POST", "videos", body, headers).get("id"));
            }

            public VideoResult query(String taskId) {
                var result = transport.call("GET", "videos/" + VideoHttpTransport.taskId(taskId), null, Map.of());
                var status =
                        switch (String.valueOf(result.get("status"))) {
                            case "queued" -> VideoResult.Status.QUEUED;
                            case "in_progress" -> VideoResult.Status.RUNNING;
                            case "completed" -> VideoResult.Status.SUCCEEDED;
                            default -> VideoResult.Status.FAILED;
                        };
                if (status == VideoResult.Status.FAILED) {
                    String code = result.get("error") instanceof String value
                                    && GatewayVideoModel.failureMessage(value) != null
                            ? value
                            : "video_generation_failed";
                    return new VideoResult(status, null, code, Map.of(), diagnostic(result.get("diagnostic")));
                }
                return new VideoResult(status, (String) result.get("url"), null, Map.of());
            }

            public boolean cancel(String taskId) {
                return false;
            }

            public Map<String, Object> parameterSchema() {
                if (ti2v)
                    return Map.of(
                            "type",
                            "object",
                            "additionalProperties",
                            false,
                            "properties",
                            Map.of(
                                    "duration", Map.of("type", "integer", "minimum", 1, "maximum", 10),
                                    "size",
                                            Map.of(
                                                    "type",
                                                    "string",
                                                    "enum",
                                                    List.of("576x320", "320x576", "416x416", "384x512", "512x384")),
                                    "img_url",
                                            Map.of(
                                                    "type",
                                                    "string",
                                                    "pattern",
                                                    "^data:image/(png|jpeg|webp);base64,")));
                return Map.of(
                        "type",
                        "object",
                        "additionalProperties",
                        false,
                        "properties",
                        Map.of(
                                "duration", Map.of("type", "integer", "minimum", 1, "maximum", 5),
                                "size",
                                        Map.of(
                                                "type",
                                                "string",
                                                "enum",
                                                List.of("320x192", "480x320", "640x352", "832x480"))));
            }
        };
    }

    private static VideoResult.Diagnostic diagnostic(Object raw) {
        if (!(raw instanceof Map<?, ?> data)
                || !(data.get("stage") instanceof String stage)
                || !Set.of("queue", "model_start", "inference", "encode", "write", "recovery")
                        .contains(stage)) return null;
        var numbers = new java.util.LinkedHashMap<String, Integer>();
        for (var key :
                List.of("http_status", "exit_code", "free_mib", "requested_mib", "expected_frames", "actual_frames")) {
            if (data.get(key) instanceof Integer number) numbers.put(key, number);
        }
        return new VideoResult.Diagnostic(stage, numbers);
    }
}
