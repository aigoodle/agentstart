package io.aigoodle.common.util;

import java.util.*;

/** Chat projection of stored media; provider receipts and storage metadata stay outside model history. */
public final class ArtifactMessages {
    private ArtifactMessages() {}

    public static Map<String, Object> compact(Object value) {
        Object parsed = value;
        if (value instanceof String text) {
            if (text.length() > 2_000_000 || !text.stripLeading().startsWith("{")) return null;
            try {
                parsed = JsonUtils.parse(text, Object.class);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
        if (!(parsed instanceof Map<?, ?> map) || Boolean.FALSE.equals(map.get("success"))) return null;
        if (map.get("data") instanceof Map<?, ?> data) {
            var nested = compact(data);
            if (nested != null) return nested;
        }
        var files = new LinkedHashMap<String, Map<String, Object>>();
        collect(map.get("files"), files);
        if (files.isEmpty()) collect(map.get("images"), files);
        if (files.isEmpty()) collect(map.get("video"), files);
        if (files.isEmpty()) return null;
        String text = map.get("text") instanceof String t && !t.isBlank() ? t : defaultText(files.values());
        var result = new LinkedHashMap<String, Object>();
        result.put("text", text);
        result.put("files", List.copyOf(files.values()));
        return result;
    }

    private static void collect(Object value, Map<String, Map<String, Object>> files) {
        if (value instanceof List<?> list) {
            for (var item : list) collect(item, files);
            return;
        }
        if (!(value instanceof Map<?, ?> file)
                || !(file.get("artifactId") instanceof String id)
                || !id.matches("(?:[1-9][0-9]{0,18}|[a-f0-9]{64})")
                || !(file.get("url") instanceof String url)
                || !(file.get("kind") instanceof String kind)) return;
        if (file.get("status") != null && !"READY".equals(file.get("status"))) return;
        try {
            var uri = java.net.URI.create(url);
            boolean http = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
            if ((!http && !url.startsWith("/"))
                    || uri.getUserInfo() != null
                    || uri.getRawQuery() != null
                    || uri.getFragment() != null) return;
        } catch (IllegalArgumentException invalid) {
            return;
        }
        var minimal = new LinkedHashMap<String, Object>();
        minimal.put("artifactId", id);
        minimal.put("kind", kind);
        minimal.put("url", url);
        files.putIfAbsent(id, minimal);
    }

    private static String defaultText(Collection<Map<String, Object>> files) {
        if (files.stream().allMatch(f -> "image".equals(f.get("kind")))) return "已生成 " + files.size() + " 张图片。";
        if (files.stream().allMatch(f -> "video".equals(f.get("kind")))) return "已生成 " + files.size() + " 段视频。";
        return "已生成 " + files.size() + " 个文件。";
    }

    public static String chatText(String text) {
        var compact = compact(text);
        return compact == null ? text : JsonUtils.toJson(compact);
    }

    /** Ordinary model memory carries identity and a short description, never repeated storage URLs. */
    public static String modelText(String text) {
        var compact = compact(text);
        if (compact == null) return text;
        var result = new StringBuilder((String) compact.get("text"));
        for (var raw : (List<?>) compact.get("files")) {
            var file = (Map<?, ?>) raw;
            result.append("\n[文件 kind=")
                    .append(file.get("kind"))
                    .append(", artifactId=")
                    .append(file.get("artifactId"))
                    .append("]");
        }
        return result.toString();
    }
}
