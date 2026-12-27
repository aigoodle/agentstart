package io.aigoodle.model.speech;

import io.aigoodle.common.util.AudioFormat;
import io.aigoodle.common.util.JsonUtils;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** 不跟随重定向，不重试计费请求，不将供应商响应或密钥放入错误消息。 */
public final class SpeechHttp {
    private static final HttpClient CLIENT =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private SpeechHttp() {}

    public static HttpRequest.Builder request(String url, String contentType) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", contentType);
    }

    public static byte[] audio(HttpRequest request) {
        return send(request, AudioFormat.MAX_BYTES);
    }

    public static Map<String, Object> json(HttpRequest request) {
        var data = send(request, 1024 * 1024);
        try {
            return JsonUtils.parseMap(new String(data, StandardCharsets.UTF_8));
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("语音服务未返回有效的 JSON");
        }
    }

    private static byte[] send(HttpRequest request, int limit) {
        try {
            var response = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() != 200) {
                    throw new IllegalStateException("语音服务请求失败，HTTP " + response.statusCode());
                }
                var data = stream.readNBytes(limit + 1);
                if (data.length > limit) throw new IllegalStateException("语音服务响应过大，请缩短输入");
                return data;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("语音请求已中断");
        } catch (IOException failed) {
            throw new IllegalStateException("语音服务连接失败或超时");
        }
    }
}
