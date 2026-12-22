package io.aigoodle.workflow.chat;

import io.aigoodle.common.util.ArtifactMessages;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.variable.VariablePool;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Public presentation policy for a media node. Never expose the invocation or model configuration. */
public record WorkflowTaskCard(
        String type,
        String title,
        String runningText,
        boolean showOnStart,
        boolean showOnSuccess,
        Map<String, Object> parameters,
        String resultPath) {

    public static WorkflowTaskCard resolve(NodeDef node, VariablePool pool) {
        boolean videoNode = node.getType() == NodeType.VIDEO_GENERATION;
        if (!videoNode && node.getType() != NodeType.CONNECTOR) return null;
        if (!videoNode && "CHANNEL_MESSAGE".equalsIgnoreCase(node.getString("connectorMode"))) return null;
        var config = map(node.get("taskCard"));
        if (Boolean.FALSE.equals(config.get("enabled"))) return null;
        boolean plugin = "plugin".equals(node.getString("provider"));
        boolean generate = plugin && "generate".equals(node.getString("actionId"));
        boolean image = generate && "media.image".equals(node.getString("connectorId"));
        boolean video = videoNode || (generate && "media.video".equals(node.getString("connectorId")));
        boolean compose = plugin
                && "media.compose".equals(node.getString("connectorId"))
                && "compose".equals(node.getString("actionId"));
        if (!image && !video && !compose && !Boolean.TRUE.equals(config.get("enabled"))) return null;

        var inputs = videoNode ? node.getData() : map(node.get("inputs"));
        var arguments = map(inputs.get("parameters"));
        boolean narration = video && (!map(arguments.get("narration")).isEmpty()
                || !map(arguments.get("nativeSpeech")).isEmpty());
        String type = image ? "image" : narration ? "digital-human" : "video";
        if (config.get("type") instanceof String value
                && Set.of("image", "video", "digital-human").contains(value)) type = value;
        String title =
                switch (type) {
                    case "image" -> "图片生成";
                    case "digital-human" -> "数字人视频";
                    default -> compose ? "视频合成" : "视频生成";
                };
        String running =
                switch (type) {
                    case "image" -> "正在生成图片";
                    case "digital-human" -> "正在生成数字人视频";
                    default -> compose ? "正在合成视频" : "正在生成视频";
                };
        String path = null;
        if (config.get("resultSelector") instanceof List<?> selector && !selector.isEmpty()) {
            var parts = selector.stream().map(String::valueOf).toList();
            if (parts.getFirst().equals(node.getId()) && parts.size() > 1) parts = parts.subList(1, parts.size());
            path = String.join(".", parts);
        }
        var parameters = new LinkedHashMap<String, Object>();
        for (String key : List.of("size", "count", "n", "duration", "resolution", "ratio")) {
            Object value = arguments.containsKey(key) ? arguments.get(key) : inputs.get(key);
            if (value instanceof String ref && ref.length() >= 6 && ref.startsWith("{{#") && ref.endsWith("#}}"))
                value = pool.get(ref.substring(3, ref.length() - 3).trim());
            if (!(value instanceof Number || value instanceof String)) continue;
            String text = value.toString().trim();
            if (text.length() > 20) continue;
            switch (key) {
                case "count", "n", "duration" -> {
                    if (text.matches("[1-9][0-9]{0,3}"))
                        parameters.putIfAbsent(key.equals("n") ? "count" : key, Integer.valueOf(text));
                }
                case "ratio" -> {
                    if (text.matches("[0-9]{1,4}:[0-9]{1,4}")) parameters.put(key, text);
                }
                default -> {
                    if (text.matches("[0-9]{1,5}(?:[xX*×][0-9]{1,5}|[kKpP])")) parameters.put(key, text);
                }
            }
        }
        return new WorkflowTaskCard(
                type,
                label(config.get("title"), label(node.getString("label"), label(node.getTitle(), title))),
                label(config.get("runningText"), running),
                !Boolean.FALSE.equals(config.get("showOnStart")),
                !Boolean.FALSE.equals(config.get("showOnSuccess")),
                Map.copyOf(parameters),
                path);
    }

    /** A selector is restricted to this node's outputs. Only ready, public artifact references may leave it. */
    public List<Map<String, Object>> files(Map<String, Object> outputs) {
        if (outputs == null || outputs.isEmpty()) return List.of();
        Object value = outputs;
        if (resultPath != null) {
            var local = new VariablePool();
            local.putAll("output", outputs);
            value = local.get("output." + resultPath);
        } else if (outputs.get("result") instanceof Map<?, ?> result && result.containsKey("data")) {
            value = result.get("data");
        }
        if (value instanceof List<?> || value instanceof Map<?, ?> file && file.containsKey("artifactId"))
            value = Map.of("files", value);
        var projection = ArtifactMessages.compact(value);
        if (projection == null || !(projection.get("files") instanceof List<?> files)) return List.of();
        var result = new ArrayList<Map<String, Object>>();
        for (Object item : files) {
            var file = map(item);
            String kind = "image".equals(type) ? "image" : "video";
            if (kind.equals(file.get("kind")) && file.get("url") instanceof String url && !url.startsWith("//")) {
                result.add(Map.of("artifactId", file.get("artifactId"), "url", url, "kind", kind, "type", kind));
            }
        }
        return result;
    }

    private static String label(Object value, String fallback) {
        if (!(value instanceof String text) || text.isBlank()) return fallback;
        text = text.strip();
        return text.substring(0, Math.min(text.length(), 120));
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }
}
