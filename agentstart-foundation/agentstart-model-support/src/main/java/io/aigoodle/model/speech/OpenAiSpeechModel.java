package io.aigoodle.model.speech;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.ModelEndpoint;
import java.net.URI;
import java.net.http.HttpRequest.BodyPublishers;
import java.util.LinkedHashMap;
import java.util.UUID;

/** 同一协议适用于官方服务及在模型中心配置的兼容网关。 */
public final class OpenAiSpeechModel implements SpeechModel {
    private final String base;
    private final String token;
    private final String model;

    public OpenAiSpeechModel(ModelEndpoint endpoint, String defaultUrl) {
        var url = endpoint.resolveBaseUrl(defaultUrl);
        if (url == null || url.isBlank()) throw new IllegalArgumentException("请配置语音服务地址");
        var uri = URI.create(url.replaceAll("/+$", ""));
        if (uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))) {
            throw new IllegalArgumentException("语音服务地址无效");
        }
        base = uri + (uri.getPath().isEmpty() ? "/v1" : "") + "/audio/";
        token = "Bearer " + endpoint.getApiKey();
        model = endpoint.getModelName();
    }

    @Override
    public byte[] synthesize(Synthesis request) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("model", model);
        payload.put("input", request.text());
        payload.put("voice", request.voice().isBlank() ? "alloy" : request.voice());
        payload.put("speed", request.speed());
        payload.put("response_format", request.format());
        if (!request.instructions().isBlank()) payload.put("instructions", request.instructions());
        return SpeechHttp.audio(SpeechHttp.request(base + "speech", "application/json")
                .header("Authorization", token)
                .POST(BodyPublishers.ofString(JsonUtils.toJson(payload)))
                .build());
    }

    @Override
    public String transcribe(Transcription request) {
        var format = io.aigoodle.common.util.AudioFormat.detect(request.data());
        var boundary = UUID.randomUUID().toString();
        String fields = field(boundary, "model", model) + field(boundary, "response_format", "json");
        if (!request.language().isBlank())
            fields += field(boundary, "language", request.language().substring(0, 2));
        String header =
                fields + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio."
                        + format.extension() + "\"\r\nContent-Type: " + format.mime() + "\r\n\r\n";
        var body = BodyPublishers.concat(
                BodyPublishers.ofString(header),
                BodyPublishers.ofByteArray(request.data()),
                BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
        var response =
                SpeechHttp.json(SpeechHttp.request(base + "transcriptions", "multipart/form-data; boundary=" + boundary)
                        .header("Authorization", token)
                        .POST(body)
                        .build());
        if (response.get("text") instanceof String text) return text;
        throw new IllegalStateException("语音服务未返回转写文本");
    }

    private static String field(String boundary, String name, String value) {
        return "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n";
    }
}
