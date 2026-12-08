package io.aigoodle.agent.service;

import io.aigoodle.common.util.JsonUtils;
import java.util.List;
import java.util.Map;

/** Reads the persisted selection while retaining legacy empty-allowlist semantics. */
final class AgentToolSelection {
    private AgentToolSelection() {}

    static boolean configured(String json) {
        return settings(json).containsKey("tools");
    }

    static List<String> names(String json, List<String> fallback) {
        Map<String, Object> config = settings(json);
        if (!config.containsKey("tools")) return fallback;
        if (!(config.get("tools") instanceof List<?> tools))
            throw new IllegalArgumentException("Agent tools must be an array");
        return tools.stream()
                .map(value -> {
                    if (!(value instanceof Map<?, ?> tool)
                            || !(tool.get("name") instanceof String name)
                            || name.isBlank()) throw new IllegalArgumentException("Each Agent tool requires a name");
                    return tool;
                })
                .filter(tool -> !Boolean.FALSE.equals(tool.get("enabled")))
                .map(tool -> ((String) tool.get("name")).trim())
                .distinct()
                .toList();
    }

    private static Map<String, Object> settings(String json) {
        if (json == null || json.isBlank()) return Map.of();
        var value = JsonUtils.parseMap(json);
        return value == null ? Map.of() : value;
    }
}
