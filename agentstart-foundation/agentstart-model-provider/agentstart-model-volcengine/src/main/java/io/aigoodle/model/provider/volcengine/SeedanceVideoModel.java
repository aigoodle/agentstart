package io.aigoodle.model.provider.volcengine;

import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.*;
import java.util.*;

/** Ark transport only; platform owns model credentials, durable tasks and orchestration. */
public final class SeedanceVideoModel implements VideoModel {
    private final VideoHttpTransport http;
    private final String model;
    private final DigitalHumanCapabilities speech;

    public SeedanceVideoModel(ModelEndpoint endpoint) {
        http = new VideoHttpTransport(
                endpoint.resolveBaseUrl(VolcengineArkModelProvider.DEFAULT_BASE_URL), endpoint.getApiKey());
        // A provider-wide chat endpointId must not silently select a different video model.
        model = endpoint.getModelName();
        String profile = model.startsWith("ep-") ? endpoint.propertyOrDefault("seedanceProfile", model) : model;
        if (profile.matches("(?:doubao-)?seedance-1-5-pro(?:-[0-9]{6})?"))
            speech = new DigitalHumanCapabilities(true, false, 4, 12);
        else if (profile.matches("(?:doubao-)?seedance-2-0(?:-fast)?(?:-[0-9]{6})?"))
            speech = new DigitalHumanCapabilities(true, false, 4, 15);
        else speech = DigitalHumanCapabilities.NONE;
    }

    @Override
    public DigitalHumanCapabilities digitalHuman() {
        return speech;
    }

    @Override
    public List<String> operations() {
        return speech.nativeSpeech() ? List.of("TEXT_TO_VIDEO", "IMAGE_TO_VIDEO") : VideoModel.super.operations();
    }

    @Override
    public void configureDigitalHuman(Map<String, Object> parameters, boolean nativeSpeech) {
        parameters.put("generate_audio", true);
        parameters.put("ratio", "adaptive");
        parameters.putIfAbsent("resolution", "720p");
        if (parameters.get("resolution") instanceof String resolution)
            parameters.put("resolution", resolution.toLowerCase(Locale.ROOT));
    }

    @Override
    public String submit(VideoRequest request) {
        if (request.prompt().length() > 10000)
            throw new IllegalArgumentException("Seedance prompt exceeds 10000 characters");
        var body = new LinkedHashMap<String, Object>(request.parameters());
        body.put("model", model);
        var content = new ArrayList<Map<String, Object>>();
        content.add(Map.of("type", "text", "text", request.prompt()));
        if (body.containsKey("img_url")) {
            if (!speech.nativeSpeech() || !(body.remove("img_url") instanceof String image)
                    || !(image.startsWith("data:image/") && image.contains(";base64,")
                            || image.startsWith("https://") || image.startsWith("http://")))
                throw new IllegalArgumentException("所选模型不支持该人物首帧，请检查模型和图片");
            content.add(Map.of("type", "image_url", "image_url", Map.of("url", image), "role", "first_frame"));
        }
        body.put("content", content);
        var response = http.call("POST", "contents/generations/tasks", body, Map.of());
        if (!(response.get("id") instanceof String taskId))
            throw new IllegalStateException("Video provider returned no task ID");
        return VideoHttpTransport.taskId(taskId);
    }

    @Override
    public VideoResult query(String taskId) {
        var reply = http.call("GET", "contents/generations/tasks/" + VideoHttpTransport.taskId(taskId), null, Map.of());
        var status =
                VideoResult.Status.valueOf(String.valueOf(reply.get("status")).toUpperCase(Locale.ROOT));
        var content = reply.get("content") instanceof Map<?, ?> map ? map : Map.of();
        String url = content.get("video_url") instanceof String value ? value : null;
        if (status == VideoResult.Status.SUCCEEDED && (url == null || url.isBlank()))
            throw new IllegalStateException("Video provider returned no video URL");
        return new VideoResult(
                status,
                url,
                reply.get("error") instanceof Map<?, ?> error ? String.valueOf(error.get("code")) : null,
                reply.get("usage") instanceof Map<?, ?> usage
                        ? io.aigoodle.common.util.JsonUtils.convert(usage, Map.class)
                        : Map.of());
    }

    @Override
    public boolean cancel(String taskId) {
        var state = query(taskId);
        if (state.terminal()) return true;
        if (state.status() != VideoResult.Status.QUEUED) return false;
        http.call("DELETE", "contents/generations/tasks/" + VideoHttpTransport.taskId(taskId), null, Map.of());
        return query(taskId).terminal();
    }

    @Override
    public Map<String, Object> parameterSchema() {
        var properties = new LinkedHashMap<String, Object>(Map.of(
                        "duration", Map.of("type", "integer", "minimum", speech.nativeSpeech() ? speech.minSeconds() : 2,
                                "maximum", speech.nativeSpeech() ? speech.maxSeconds() : 12, "title", "时长（秒）"),
                        "ratio",
                                Map.of(
                                        "type",
                                        "string",
                                        "enum",
                                        List.of("16:9", "9:16", "1:1", "4:3", "3:4", "21:9", "adaptive"),
                                        "title",
                                        "画面比例"),
                        "resolution",
                                Map.of("type", "string", "enum", List.of("480p", "720p", "1080p"), "title", "分辨率"),
                        "generate_audio", Map.of("type", "boolean", "title", "生成音频"),
                        "watermark", Map.of("type", "boolean", "title", "水印"),
                        "seed", Map.of("type", "integer", "minimum", -1, "maximum", 4294967295L, "title", "随机种子")));
        if (speech.nativeSpeech())
            properties.put("img_url", Map.of("type", "string", "minLength", 1, "title", "人物首帧"));
        return Map.of("type", "object", "additionalProperties", false, "properties", properties);
    }
}
