package io.aigoodle.plugin.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.plugin.Plugin;
import io.aigoodle.plugin.PluginContext;
import io.aigoodle.plugin.PluginInvocation;
import io.aigoodle.plugin.PluginManifest;
import io.aigoodle.plugin.PluginManifests;
import io.aigoodle.plugin.PluginResult;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;

/** Only this adapter sees both image bytes and the connection's secret. Never echo remote errors. */
public final class OcrPlugin implements Plugin {
    private static final int MAX_IMAGE = 10 * 1024 * 1024;
    private static final int MAX_RESPONSE = 2 * 1024 * 1024;
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private static final byte[] JPEG = {(byte) 255, (byte) 216, (byte) 255};
    private final PluginManifest manifest;
    private final OcrConfigurationPolicy policy;
    private final ArtifactService artifacts;

    public OcrPlugin(OcrConfigurationPolicy policy, ArtifactService artifacts) throws IOException {
        this.manifest = PluginManifests.load(new ClassPathResource("plugins/ocr/manifest.yaml"));
        this.policy = policy;
        this.artifacts = artifacts;
    }

    @Override
    public PluginManifest manifest() {
        return manifest;
    }

    @Override
    public List<InternalInput> internalInputs() {
        return List.of(
                new InternalInput(
                        "knowledge-ocr",
                        "recognize",
                        """
                {"type":"object","additionalProperties":false,"required":["imageBase64","mimeType"],"properties":{
                  "imageBase64":{"type":"string","minLength":1,"maxLength":13981016},
                  "mimeType":{"type":"string","enum":["image/png","image/jpeg"]}
                }}
                """));
    }

    @Override
    public PluginResult execute(PluginInvocation invocation, PluginContext context) {
        if (!"recognize".equals(invocation.actionId()))
            return PluginResult.failure("ocr_unknown_action", "不支持的 OCR 操作", false);
        Map<String, String> payload;
        try {
            payload = image(invocation.inputs(), context);
        } catch (RuntimeException | IOException invalidImage) {
            return PluginResult.failure("ocr_invalid_image", "请使用有权限读取的 PNG 或 JPEG 图片，大小不超过 10 MiB", false);
        }
        try {
            URI endpoint = policy.resolve(context.configuration(), context.credentials());
            return recognize(endpoint, (String) context.credentials().get("token"), payload);
        } catch (IllegalArgumentException invalidConnection) {
            return PluginResult.failure("ocr_invalid_configuration", "请检查 OCR 服务地址、部署白名单与凭证", false);
        } catch (IOException unavailable) {
            return PluginResult.failure("ocr_service_unavailable", "无法连接 OCR 服务或读取响应", true);
        }
    }

    private Map<String, String> image(Map<String, Object> inputs, PluginContext context) throws IOException {
        var identity = context.identity();
        byte[] bytes;
        String mimeType;
        String encoded;
        if ("knowledge-ocr".equals(identity.attributes().get("surface"))
                && inputs.keySet().equals(Set.of("imageBase64", "mimeType"))) {
            encoded = (String) inputs.get("imageBase64");
            if (encoded.length() > (MAX_IMAGE + 2) / 3 * 4) throw new IllegalArgumentException();
            bytes = Base64.getDecoder().decode(encoded);
            mimeType = (String) inputs.get("mimeType");
        } else {
            if (artifacts == null
                    || identity.userId() == null
                    || identity.userId().isBlank()
                    || !inputs.keySet().equals(Set.of("artifactId"))) throw new IllegalArgumentException();
            String id = (String) inputs.get("artifactId");
            var artifact = artifacts.get(identity.tenantId(), identity.userId(), id);
            if (!"READY".equals(artifact.status()) || artifact.byteSize() < 1 || artifact.byteSize() > MAX_IMAGE)
                throw new IllegalArgumentException();
            mimeType = artifact.mimeType();
            try (var stream = artifacts.open(identity.tenantId(), identity.userId(), id, 0, artifact.byteSize())) {
                bytes = stream.readNBytes((int) artifact.byteSize());
                if (bytes.length != artifact.byteSize()) throw new IllegalArgumentException();
            }
            encoded = Base64.getEncoder().encodeToString(bytes);
        }
        byte[] magic =
                switch (mimeType) {
                    case "image/png" -> PNG;
                    case "image/jpeg" -> JPEG;
                    default -> throw new IllegalArgumentException();
                };
        if (bytes.length > MAX_IMAGE
                || bytes.length <= magic.length
                || !Arrays.equals(magic, 0, magic.length, bytes, 0, magic.length)) throw new IllegalArgumentException();
        return Map.of("imageBase64", encoded, "mimeType", mimeType);
    }

    private PluginResult recognize(URI endpoint, String token, Map<String, String> payload) throws IOException {
        var http = (HttpURLConnection) endpoint.toURL().openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(5_000);
            http.setReadTimeout(45_000);
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json");
            if (token != null) http.setRequestProperty("Authorization", "Bearer " + token);
            byte[] body = JsonUtils.toJson(payload).getBytes(StandardCharsets.UTF_8);
            http.setFixedLengthStreamingMode(body.length);
            try (var out = http.getOutputStream()) {
                out.write(body);
            }
            int status = http.getResponseCode();
            if (status < 200 || status >= 300)
                return PluginResult.failure("ocr_service_error", "OCR 服务未成功处理图片", status == 429 || status >= 500);
            try (var in = http.getInputStream()) {
                byte[] bytes = in.readNBytes(MAX_RESPONSE + 1);
                if (bytes.length > MAX_RESPONSE) throw new IllegalArgumentException();
                var json = JsonUtils.readTree(new String(bytes, StandardCharsets.UTF_8));
                return PluginResult.success(project(json, token, payload.get("imageBase64")));
            } catch (RuntimeException invalidResponse) {
                return PluginResult.failure("ocr_invalid_response", "OCR 服务返回的数据格式或大小不符合约定", false);
            }
        } finally {
            http.disconnect();
        }
    }

    private Map<String, Object> project(JsonNode json, String token, String encoded) {
        String text = text(json, token, encoded);
        var blocks = new ArrayList<Map<String, Object>>();
        if (json.has("blocks")) {
            if (!json.get("blocks").isArray() || json.get("blocks").size() > 10_000)
                throw new IllegalArgumentException();
            for (JsonNode item : json.get("blocks")) {
                var block = new LinkedHashMap<String, Object>();
                block.put("text", text(item, token, encoded));
                if (item.has("confidence")) {
                    double confidence = nonNegative(item.get("confidence"));
                    if (confidence > 1) throw new IllegalArgumentException();
                    block.put("confidence", confidence);
                }
                if (item.has("bbox")) {
                    JsonNode box = item.get("bbox");
                    if (!box.isArray() || box.size() != 4) throw new IllegalArgumentException();
                    var coords = new ArrayList<Double>(4);
                    for (JsonNode value : box) coords.add(nonNegative(value));
                    block.put("bbox", coords);
                }
                blocks.add(block);
            }
        }
        return Map.of("text", text, "blocks", blocks);
    }

    private static String text(JsonNode node, String token, String encoded) {
        String text = node.path("text").textValue();
        if (text == null || (token != null && text.contains(token)) || text.contains(encoded))
            throw new IllegalArgumentException();
        return text;
    }

    private static double nonNegative(JsonNode node) {
        double value = node.doubleValue();
        if (!node.isNumber() || !Double.isFinite(value) || value < 0) throw new IllegalArgumentException();
        return value;
    }
}
