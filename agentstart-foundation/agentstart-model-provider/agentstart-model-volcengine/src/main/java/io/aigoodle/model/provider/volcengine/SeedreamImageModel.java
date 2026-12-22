package io.aigoodle.model.provider.volcengine;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.image.ImageModel;
import io.aigoodle.model.provider.ModelEndpoint;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Seedream JSON image generation API; reference URLs are fetched by the vendor. */
public final class SeedreamImageModel implements ImageModel {
    private final ModelEndpoint endpoint;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public SeedreamImageModel(ModelEndpoint endpoint) {
        this.endpoint = endpoint;
    }

    @Override
    public Map<String, Object> generate(String prompt, List<String> images, Map<String, Object> parameters) {
        if (endpoint.getApiKey() == null || endpoint.getApiKey().isBlank())
            throw new IllegalArgumentException("Image provider API key is required");
        if (prompt == null || prompt.isBlank()) throw new IllegalArgumentException("Image prompt is required");
        if (!images.isEmpty() && endpoint.getModelName().contains("t2i"))
            throw new IllegalArgumentException("This image model supports text-to-image only; select Seedream 4.x");
        String size = String.valueOf(parameters.getOrDefault("size", "2K"));
        if (!Set.of("1K", "2K", "4K").contains(size) && !size.matches("[1-9][0-9]{2,3}x[1-9][0-9]{2,3}"))
            throw new IllegalArgumentException("Invalid image size");
        if (!Set.of("size", "watermark", "seed", "timeoutSeconds").containsAll(parameters.keySet()))
            throw new IllegalArgumentException("Unsupported image parameter");
        var body = new LinkedHashMap<String, Object>(parameters);
        body.remove("timeoutSeconds");
        body.put("model", endpoint.getModelName());
        body.put("prompt", prompt);
        body.put("size", size);
        body.put("response_format", "url");
        body.put("stream", false);
        body.put("sequential_image_generation", "disabled");
        if (!images.isEmpty()) body.put("image", images.size() == 1 ? images.getFirst() : images);
        URI base = URI.create(endpoint.resolveBaseUrl(VolcengineArkModelProvider.DEFAULT_BASE_URL)
                        .replaceAll("/+$", "") + "/");
        if (base.getHost() == null
                || !Set.of("https", "http").contains(base.getScheme())
                || base.getUserInfo() != null
                || base.getQuery() != null
                || base.getFragment() != null)
            throw new IllegalArgumentException("Image endpoint must be HTTP(S) without credentials or query");
        Duration timeout = io.aigoodle.model.image.ImageModelTimeout.resolve(parameters);
        var request = HttpRequest.newBuilder(base.resolve("images/generations"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + endpoint.getApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)))
                .build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300)
                    throw new PlatformException(
                            "image_upstream_http", "Image provider HTTP " + response.statusCode(), null);
                byte[] bytes = stream.readNBytes(1_048_577);
                if (bytes.length > 1_048_576) throw new IllegalStateException("Image response too large");
                var json = JsonUtils.readTree(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                var result = new ArrayList<Map<String, Object>>();
                for (var item : json.path("data")) {
                    String url = item.path("url").asText("");
                    if (!url.isBlank())
                        result.add(Map.of("url", url, "size", item.path("size").asText(size)));
                }
                if (result.isEmpty())
                    throw new PlatformException("image_empty_result", "Image provider returned no images", null);
                return Map.of(
                        "images",
                        result,
                        "imageUrl",
                        result.getFirst().get("url"),
                        "usage",
                        json.path("usage").isObject() ? JsonUtils.convert(json.path("usage"), Map.class) : Map.of());
            }
        } catch (HttpTimeoutException failure) {
            throw new PlatformException("image_timeout", "图片模型请求超过配置的 " + timeout.toSeconds() + " 秒，生成结果尚未确认", null);
        } catch (IOException failure) {
            throw new PlatformException(
                    "image_transport_unknown", "Image response unavailable; generation may have been accepted", null);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new PlatformException("image_interrupted", "Image generation interrupted", null);
        }
    }
}
