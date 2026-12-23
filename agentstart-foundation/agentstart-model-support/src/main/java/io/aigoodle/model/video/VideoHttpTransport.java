package io.aigoodle.model.video;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** Bounded requests, no redirects/retries, no credential-bearing error bodies. */
public final class VideoHttpTransport {
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final URI base;
    private final String apiKey;

    public VideoHttpTransport(String baseUrl, String apiKey) {
        base = URI.create(baseUrl.replaceAll("/+$", "") + "/");
        if (base.getHost() == null
                || !("https".equals(base.getScheme()) || "http".equals(base.getScheme()))
                || base.getUserInfo() != null
                || base.getQuery() != null
                || base.getFragment() != null)
            throw new IllegalArgumentException("Video endpoint must be HTTP(S) without credentials or query");
        if (apiKey == null || apiKey.isBlank())
            throw new IllegalArgumentException("Video provider API Key is required");
        this.apiKey = apiKey;
    }

    public Map<String, Object> call(String method, String path, Object body, Map<String, String> headers) {
        var request = HttpRequest.newBuilder(base.resolve(path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json");
        headers.forEach(request::header);
        request.method(
                method,
                body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)));
        try {
            var reply = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = reply.body()) {
                if (reply.statusCode() >= 400 && reply.statusCode() < 500 && reply.statusCode() != 408)
                    throw new VideoSubmissionRejectedException("video_http_" + reply.statusCode());
                if (reply.statusCode() < 200 || reply.statusCode() >= 300)
                    throw new PlatformException(
                            "video_upstream_http", "Video provider HTTP " + reply.statusCode(), null);
                byte[] bytes = stream.readNBytes(1_048_577);
                if (bytes.length > 1_048_576)
                    throw new PlatformException("video_response_size", "Video response too large", null);
                String text = new String(bytes, StandardCharsets.UTF_8);
                return text.isBlank() ? Map.of() : JsonUtils.parseMap(text);
            }
        } catch (IOException exception) {
            throw new PlatformException(
                    "video_transport_unknown",
                    "Video response unavailable; do not resubmit an uncertain generation",
                    null);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new PlatformException("video_interrupted", "Video request interrupted", null);
        }
    }

    /** Fetch only the configured gateway's content endpoint, never the URL returned in a task response. */
    public void downloadVideo(String id, java.nio.file.Path target) throws IOException {
        var request = HttpRequest.newBuilder(base.resolve("videos/" + taskId(id) + "/content"))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .GET()
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() != 200) throw new IOException("Video content HTTP " + response.statusCode());
                var header = stream.readNBytes(8);
                if (header.length != 8 || !"ftyp".equals(new String(header, 4, 4, StandardCharsets.US_ASCII)))
                    throw new IOException("Expected MP4 video");
                try (var out = java.nio.file.Files.newOutputStream(target)) {
                    out.write(header);
                    long total = header.length;
                    byte[] buffer = new byte[65536];
                    for (int n; (n = stream.read(buffer)) != -1; ) {
                        total += n;
                        if (total > 64L * 1024 * 1024) throw new IOException("Video exceeds 64 MB");
                        out.write(buffer, 0, n);
                    }
                    if (total == header.length) throw new IOException("Empty MP4 video");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Video download interrupted", e);
        }
    }

    public static String taskId(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9_-]{1,255}"))
            throw new IllegalArgumentException("Invalid video task ID");
        return value;
    }
}
