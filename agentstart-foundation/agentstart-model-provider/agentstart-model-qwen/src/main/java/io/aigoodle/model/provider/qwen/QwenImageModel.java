package io.aigoodle.model.provider.qwen;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.image.ImageModel;
import io.aigoodle.model.provider.ModelEndpoint;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/** Qwen-Image native synchronous generation/editing protocol. */
public final class QwenImageModel implements ImageModel {
    private static final String PATH = "/services/aigc/multimodal-generation/generation";
    private final ModelEndpoint endpoint;
    private final URI uri;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public QwenImageModel(ModelEndpoint endpoint) {
        if (endpoint.getModelType() != ModelType.IMAGE) throw new IllegalArgumentException("Qwen 生图仅支持 IMAGE 类型的模型");
        if (endpoint.getModelName() == null
                || !endpoint.getModelName().matches("qwen-image-(?:2\\.0|3\\.0)(?:-pro)?(?:-\\d{4}-\\d{2}-\\d{2})?"))
            throw new IllegalArgumentException(
                    "Qwen 生图适配支持 qwen-image-2.0 和 qwen-image-3.0 系列，当前模型：" + endpoint.getModelName());
        if (endpoint.getApiKey() == null || endpoint.getApiKey().isBlank())
            throw new IllegalArgumentException("请先配置 Qwen 供应商 API Key");
        this.endpoint = endpoint;
        String base = endpoint.resolveBaseUrl("https://dashscope.aliyuncs.com").replaceAll("/+$", "");
        // Reuse the tenant's chat endpoint host/region and any gateway path prefix.
        if (base.endsWith("/api/v1" + PATH)) uri = URI.create(base);
        else uri = URI.create(base.replaceAll("/(?:compatible-mode|api)/v1$", "") + "/api/v1" + PATH);
        if (uri.getHost() == null
                || !Set.of("https", "http").contains(uri.getScheme())
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null)
            throw new IllegalArgumentException("Qwen 图片接口地址必须是无用户凭证和查询参数的 HTTP(S) 地址");
    }

    @Override
    public Map<String, Object> generate(String prompt, List<String> images, Map<String, Object> parameters) {
        if (prompt == null || prompt.isBlank()) throw new IllegalArgumentException("请输入生图提示词");
        if (images.size() > 3) throw new IllegalArgumentException("Qwen-Image 2.0 / 3.0 最多支持 3 张参考图片");
        if (!Set.of("size", "watermark", "seed", "timeoutSeconds").containsAll(parameters.keySet()))
            throw new IllegalArgumentException("不支持的 Qwen 图片参数");
        var options = new LinkedHashMap<String, Object>();
        options.put("n", 1);
        if (parameters.get("size") != null) options.put("size", size(String.valueOf(parameters.get("size"))));
        if (parameters.get("watermark") != null) {
            if (!(parameters.get("watermark") instanceof Boolean))
                throw new IllegalArgumentException("watermark 必须为布尔值");
            options.put("watermark", parameters.get("watermark"));
        }
        if (parameters.get("seed") != null) {
            Object value = parameters.get("seed");
            if (!(value instanceof Number seed)
                    || seed.doubleValue() != seed.longValue()
                    || seed.longValue() < -1
                    || seed.longValue() > 2147483647L)
                throw new IllegalArgumentException("Qwen seed 必须为 -1 或 0–2147483647 的整数");
            // The shared plugin uses -1 for a random seed; DashScope uses omission.
            if (seed.longValue() != -1) options.put("seed", seed.longValue());
        }
        var content = new ArrayList<Map<String, String>>();
        for (String image : images) content.add(Map.of("image", image));
        content.add(Map.of("text", prompt));
        var body = Map.of(
                "model", endpoint.getModelName(),
                "input", Map.of("messages", List.of(Map.of("role", "user", "content", content))),
                "parameters", options);
        Duration timeout = io.aigoodle.model.image.ImageModelTimeout.resolve(parameters);
        var request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + endpoint.getApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)))
                .build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                byte[] bytes = stream.readNBytes(1_048_577);
                if (bytes.length > 1_048_576) throw new PlatformException("image_response_size", "Qwen 图片响应过大", null);
                // Do not expose upstream error bodies, which can echo credentials or inputs.
                if (response.statusCode() < 200 || response.statusCode() >= 300)
                    throw new PlatformException("image_upstream_http", "Qwen 图片接口 HTTP " + response.statusCode(), null);
                com.fasterxml.jackson.databind.JsonNode json;
                try {
                    json = JsonUtils.readTree(new String(bytes, StandardCharsets.UTF_8));
                } catch (IllegalArgumentException invalid) {
                    throw new PlatformException("image_response_invalid", "Qwen 图片接口返回无效 JSON", null);
                }
                if (json == null || !json.isObject())
                    throw new PlatformException("image_response_invalid", "Qwen 图片接口返回无效响应", null);
                if (!json.path("code").asText("").isBlank())
                    throw new PlatformException("image_upstream_error", "Qwen 图片接口返回生成错误", null);
                var results = new ArrayList<Map<String, Object>>();
                int width = json.path("usage").path("width").asInt();
                int height = json.path("usage").path("height").asInt();
                if (width == 0) width = json.path("usage").path("output_width").asInt();
                if (height == 0)
                    height = json.path("usage").path("output_height").asInt();
                for (var choice : json.path("output").path("choices")) {
                    for (var item : choice.path("message").path("content")) {
                        String url = item.path("image").asText("");
                        if (!url.isBlank()) {
                            var image = new LinkedHashMap<String, Object>();
                            image.put("url", url);
                            if (width > 0 && height > 0) image.put("size", width + "x" + height);
                            results.add(image);
                        }
                    }
                }
                if (results.isEmpty()) throw new PlatformException("image_empty_result", "Qwen 图片接口未返回图片", null);
                return Map.of(
                        "images",
                        results,
                        "imageUrl",
                        results.getFirst().get("url"),
                        "usage",
                        json.path("usage").isObject() ? JsonUtils.convert(json.path("usage"), Map.class) : Map.of());
            }
        } catch (HttpTimeoutException failure) {
            throw new PlatformException("image_timeout", "图片模型请求超过配置的 " + timeout.toSeconds() + " 秒，生成结果尚未确认", null);
        } catch (IOException failure) {
            throw new PlatformException("image_transport_unknown", "Qwen 图片响应未确认，生成可能已提交，请勿自动重复请求", null);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new PlatformException("image_interrupted", "Qwen 图片生成已中断", null);
        }
    }

    private static String size(String value) {
        value = switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "1K" -> "1024*1024";
            case "2K" -> "2048*2048";
            case "4K" -> throw new IllegalArgumentException("Qwen-Image 不支持 4K，请选择 1K、2K 或自定义宽x高");
            default -> value.trim().toLowerCase(Locale.ROOT).replace('x', '*');
        };
        if (!value.matches("[1-9][0-9]{2,3}\\*[1-9][0-9]{2,3}"))
            throw new IllegalArgumentException("Qwen 图片尺寸应为 1K、2K 或宽x高，例如 1536x1024");
        String[] parts = value.split("\\*");
        long pixels = Long.parseLong(parts[0]) * Long.parseLong(parts[1]);
        if (pixels < 512L * 512 || pixels > 2048L * 2048)
            throw new IllegalArgumentException("Qwen-Image 图片总像素需在 512×512 至 2048×2048 之间");
        return value;
    }
}
