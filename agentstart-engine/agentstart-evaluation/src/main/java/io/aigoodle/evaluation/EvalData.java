package io.aigoodle.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

final class EvalData {
    private EvalData() {}

    static ObjectNode object() {
        return JsonUtils.mapper().createObjectNode();
    }

    static ArrayNode array() {
        return JsonUtils.mapper().createArrayNode();
    }

    static ObjectNode parse(String json) {
        return json == null ? object() : (ObjectNode) JsonUtils.readTree(json);
    }

    static String id() {
        return UUID.randomUUID().toString();
    }

    static String iso(long time) {
        return Instant.ofEpochMilli(time).toString();
    }

    static String tenant() {
        return UserContextHolder.currentTenantId();
    }

    static String actor() {
        CurrentUser user = UserContextHolder.get();
        if (user == null
                || user.getUserId() == null
                || user.getUserId().isBlank()
                || user.getPrincipalType() != null && user.getPrincipalType() != PrincipalType.USER)
            throw new PlatformException("forbidden", "评测中心需要登录管理端", null);
        return user.getUserId();
    }

    static PlatformException missing() {
        return new PlatformException("not_found", "评测资源不存在或不可访问", null);
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    static String required(JsonNode body, String key, int max) {
        JsonNode value = body.path(key);
        require(
                value.isTextual()
                        && !value.textValue().isBlank()
                        && value.textValue().length() <= max,
                key + " 必须是 1 到 " + max + " 个字符的文本");
        return value.textValue().strip();
    }

    static int number(JsonNode body, String key, int fallback, int min, int max) {
        if (!body.hasNonNull(key)) return fallback;
        JsonNode n = body.get(key);
        require(
                n.isIntegralNumber() && n.canConvertToInt() && n.asInt() >= min && n.asInt() <= max,
                key + " 必须为 " + min + " 到 " + max + " 的整数");
        return n.asInt();
    }
    // Sort keys recursively, preserving array order for rankings, steps and repeated trials.
    static String hash(JsonNode node) {
        try {
            byte[] bytes = canonical(node).toString().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static JsonNode canonical(JsonNode value) {
        if (value.isArray()) {
            ArrayNode a = array();
            value.forEach(v -> a.add(canonical(v)));
            return a;
        }
        if (!value.isObject()) return value;
        var m = new TreeMap<String, JsonNode>();
        value.fields().forEachRemaining(f -> m.put(f.getKey(), canonical(f.getValue())));
        return object().setAll(m);
    }

    private static final Set<String> PRIVATE = Set.of(
            "password",
            "authorization",
            "cookie",
            "setcookie",
            "apikey",
            "accesskey",
            "accesskeysecret",
            "secret",
            "clientsecret",
            "accesstoken",
            "refreshtoken",
            "encryptedconfig",
            "credentials",
            "privatekey",
            "idtoken",
            "xapikey",
            "authtoken",
            "token",
            "thought",
            "reasoningcontent",
            "thinking",
            "chainofthought",
            "reasoning",
            "analysis",
            "xmcpauthorization");
    private static final Pattern AUTH = Pattern.compile(
            "(?i)(?:bearer\\s+[\\w.=/+~-]{6,}|\\bsk-[\\w-]{12,}|(?:api[_-]?key|password|access[_-]?token|client[_-]?secret)\\s*[=:]\\s*[^\\s,;&]+)");

    static JsonNode scrub(JsonNode value) {
        return scrub(value, 0);
    }

    private static JsonNode scrub(JsonNode value, int depth) {
        if (depth >= 48) return JsonUtils.mapper().getNodeFactory().textNode("[REDACTED]");
        if (value.isObject()) {
            ObjectNode out = object();
            value.fields().forEachRemaining(e -> {
                String key = e.getKey().replaceAll("[-_ ]", "").toLowerCase(java.util.Locale.ROOT);
                if (PRIVATE.contains(key)) out.put(e.getKey(), "[REDACTED]");
                else out.set(e.getKey(), scrub(e.getValue(), depth + 1));
            });
            return out;
        }
        if (value.isArray()) {
            ArrayNode a = array();
            value.forEach(v -> a.add(scrub(v, depth + 1)));
            return a;
        }
        if (value.isTextual()) {
            String text = value.textValue(), trimmed = text.strip();
            if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                    || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                try {
                    var json = JsonUtils.readTree(trimmed);
                    JsonNode cleaned = scrub(json, depth + 1);
                    if (!cleaned.equals(json)) text = cleaned.toString();
                } catch (IllegalArgumentException ignored) {
                    /* Ordinary prose may start with a bracket. */
                }
            }
            return JsonUtils.mapper()
                    .getNodeFactory()
                    .textNode(AUTH.matcher(text).replaceAll("[REDACTED]"));
        }
        return value;
    }

    static void checkInput(JsonNode node) {
        require(node.toString().length() <= 4_000_000, "数据过大，请拆分为多个评测集");
        checkDepth(node, 0);
        require(scrub(node).equals(node), "请移除密钥、令牌、凭据或内部推理字段后再保存");
    }

    private static void checkDepth(JsonNode node, int depth) {
        require(depth < 48, "评测数据嵌套过深");
        if (node.isContainerNode()) node.forEach(child -> checkDepth(child, depth + 1));
    }
}
