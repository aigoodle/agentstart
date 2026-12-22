package io.aigoodle.model.provider.qwen;

import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.*;
import java.util.*;

/** DashScope's asynchronous text/image-to-video protocol for Wan 2.6. */
public final class WanVideoModel implements VideoModel {
    private final VideoHttpTransport http;
    private final String model;
    private final boolean imageToVideo;

    public WanVideoModel(ModelEndpoint endpoint) {
        model = endpoint.getModelName();
        if (!Set.of("wan2.6-t2v", "wan2.6-t2v-us", "wan2.6-i2v", "wan2.6-i2v-flash")
                .contains(model))
            throw new IllegalArgumentException("This adapter supports Wan 2.6 text/image-to-video models");
        imageToVideo = model.contains("-i2v");
        String base = endpoint.resolveBaseUrl("https://dashscope.aliyuncs.com")
                .replaceAll("/+$", "")
                .replaceAll("/(?:compatible-mode|api)/v1$", "");
        http = new VideoHttpTransport(base + "/api/v1", endpoint.getApiKey());
    }

    @Override
    public String submit(VideoRequest request) {
        if (request.prompt().length() > 1500) throw new IllegalArgumentException("Wan prompt exceeds 1500 characters");
        var parameters = new LinkedHashMap<String, Object>(request.parameters());
        var input = new LinkedHashMap<String, Object>();
        input.put("prompt", request.prompt());
        Object negative = parameters.remove("negative_prompt");
        if (negative != null) input.put("negative_prompt", negative);
        if (parameters.containsKey("audio_url")) {
            if (!digitalHuman().fixedVoice() || !(parameters.remove("audio_url") instanceof String audio))
                throw new IllegalArgumentException("当前模型无法使用该音轨，请检查配音方式");
            input.put("audio_url", QwenVideoNarrator.trustedAudio(audio).toString());
        }
        if (imageToVideo) {
            Object image = parameters.remove("img_url");
            if (!(image instanceof String url) || url.isBlank())
                throw new IllegalArgumentException("Image-to-video requires a first-frame image");
            java.net.URI uri = java.net.URI.create(url);
            if (!(url.startsWith("data:image/") && url.contains(";base64,"))
                    && (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                            || uri.getHost() == null
                            || uri.getUserInfo() != null))
                throw new IllegalArgumentException("First-frame image must be a stored image URL or data URL");
            input.put("img_url", url);
        } else if (parameters.containsKey("img_url")) {
            throw new IllegalArgumentException("Select an image-to-video model for first-frame input");
        }
        var result = http.call(
                "POST",
                "services/aigc/video-generation/video-synthesis",
                Map.of("model", model, "input", input, "parameters", parameters),
                Map.of("X-DashScope-Async", "enable"));
        if (result.get("code") instanceof String code && !code.isBlank())
            throw new VideoSubmissionRejectedException(
                    code.matches("[A-Za-z][A-Za-z0-9_.-]{0,80}") ? code : "video_provider_rejected");
        if (!(result.get("output") instanceof Map<?, ?> output) || !(output.get("task_id") instanceof String taskId))
            throw new IllegalStateException("Video provider returned no task ID");
        return VideoHttpTransport.taskId(taskId);
    }

    @Override
    public VideoResult query(String taskId) {
        var reply = http.call("GET", "tasks/" + VideoHttpTransport.taskId(taskId), null, Map.of());
        if (!(reply.get("output") instanceof Map<?, ?> output))
            throw new IllegalStateException("Video task response has no output");
        var status =
                switch (String.valueOf(output.get("task_status"))) {
                    case "PENDING" -> VideoResult.Status.QUEUED;
                    case "RUNNING" -> VideoResult.Status.RUNNING;
                    case "SUCCEEDED" -> VideoResult.Status.SUCCEEDED;
                    case "FAILED" -> VideoResult.Status.FAILED;
                    case "CANCELED" -> VideoResult.Status.CANCELLED;
                    case "UNKNOWN" -> VideoResult.Status.EXPIRED;
                    default -> throw new IllegalStateException("Unknown video task status");
                };
        String url = output.get("video_url") instanceof String value ? value : null;
        if (status == VideoResult.Status.SUCCEEDED && (url == null || url.isBlank()))
            throw new IllegalStateException("Video provider returned no video URL");
        return new VideoResult(
                status,
                url,
                output.get("code") instanceof String code ? code : null,
                reply.get("usage") instanceof Map<?, ?> usage
                        ? io.aigoodle.common.util.JsonUtils.convert(usage, Map.class)
                        : Map.of());
    }

    @Override
    public boolean cancel(String taskId) {
        // Wan offers no task cancellation API. Do not issue a second query here
        // or claim the vendor stopped; the lifecycle service queries once afterwards.
        VideoHttpTransport.taskId(taskId);
        return false;
    }

    @Override
    public DigitalHumanCapabilities digitalHuman() {
        return imageToVideo
                ? new DigitalHumanCapabilities(true, !model.endsWith("-flash"), 3, 15)
                : DigitalHumanCapabilities.NONE;
    }

    @Override
    public void configureDigitalHuman(Map<String, Object> parameters, boolean nativeSpeech) {
        parameters.putIfAbsent("resolution", "720P");
        parameters.put("prompt_extend", false);
        if (model.endsWith("-flash")) parameters.put("audio", true);
    }

    @Override
    public List<String> operations() {
        return List.of(imageToVideo ? "IMAGE_TO_VIDEO" : "TEXT_TO_VIDEO");
    }

    @Override
    public int maxPromptLength() {
        return 1500;
    }

    @Override
    public Map<String, Object> parameterSchema() {
        if (imageToVideo) return imageParameterSchema();
        return Map.of(
                "type",
                "object",
                "additionalProperties",
                false,
                "properties",
                Map.of(
                        "duration",
                                model.endsWith("-us")
                                        ? Map.of("type", "integer", "enum", List.of(5, 10), "title", "时长（秒）")
                                        : Map.of("type", "integer", "minimum", 2, "maximum", 15, "title", "时长（秒）"),
                        "size",
                                Map.of(
                                        "type",
                                        "string",
                                        "enum",
                                        List.of(
                                                "1280*720",
                                                "720*1280",
                                                "960*960",
                                                "1088*832",
                                                "832*1088",
                                                "1920*1080",
                                                "1080*1920",
                                                "1440*1440",
                                                "1632*1248",
                                                "1248*1632"),
                                        "title",
                                        "视频尺寸"),
                        "watermark", Map.of("type", "boolean", "title", "水印"),
                        "prompt_extend", Map.of("type", "boolean", "title", "扩写提示词"),
                        "seed", Map.of("type", "integer", "minimum", 0, "maximum", 2147483647, "title", "随机种子")));
    }

    private Map<String, Object> imageParameterSchema() {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("img_url", Map.of("type", "string", "minLength", 1, "title", "首帧图片"));
        if (digitalHuman().fixedVoice())
            properties.put("audio_url", Map.of("type", "string", "readOnly", true, "title", "服务端合成配音"));
        properties.put("resolution", Map.of("type", "string", "enum", List.of("720P", "1080P"), "title", "分辨率"));
        properties.put("duration", Map.of("type", "integer", "minimum", 2, "maximum", 15, "title", "时长（秒）"));
        properties.put("negative_prompt", Map.of("type", "string", "maxLength", 500, "title", "排除要求"));
        properties.put("prompt_extend", Map.of("type", "boolean", "title", "扩写提示词"));
        properties.put("watermark", Map.of("type", "boolean", "title", "水印"));
        properties.put("seed", Map.of("type", "integer", "minimum", 0, "maximum", 2147483647, "title", "随机种子"));
        properties.put("shot_type", Map.of("type", "string", "enum", List.of("single", "multi"), "title", "镜头类型"));
        if (model.endsWith("-flash")) properties.put("audio", Map.of("type", "boolean", "title", "生成音频"));
        return Map.of(
                "type",
                "object",
                "required",
                List.of("img_url"),
                "additionalProperties",
                false,
                "properties",
                properties);
    }
}
