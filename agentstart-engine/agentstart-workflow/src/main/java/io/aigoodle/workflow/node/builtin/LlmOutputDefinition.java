package io.aigoodle.workflow.node.builtin;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.NodeDef;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds the model's JSON contract from the same tree the designer exposes to downstream nodes. */
final class LlmOutputDefinition {
    private LlmOutputDefinition() {}

    static boolean enabled(NodeDef node) {
        Object flag = node.get("structOutputEnabled");
        return flag == null ? node.get("structOutput") != null : Boolean.parseBoolean(String.valueOf(flag));
    }

    static String instructions(NodeDef node) {
        if (!enabled(node) || !(node.get("structOutput") instanceof Map<?, ?> config)) return "";
        if (!(config.get("data") instanceof List<?> roots)
                || roots.isEmpty()
                || !(roots.getFirst() instanceof Map<?, ?> root)) return "";
        boolean array = "array".equals(root.get("type"));
        return "Return only valid JSON matching this JSON Schema. Do not include Markdown fences or explanations. "
                + (array
                        ? "The top-level value must be an array ([]), including when empty. "
                        : "The top-level value must be an object ({}). ")
                + "The name 'struct' is a workflow variable, not a wrapper key in your response.\n"
                + JsonUtils.toJson(schema(root));
    }

    private static Map<String, Object> schema(Map<?, ?> field) {
        Map<String, Object> result = new LinkedHashMap<>();
        String type = String.valueOf(field.containsKey("type") ? field.get("type") : "string");
        result.put("type", type);
        if (field.get("description") instanceof String description && !description.isBlank()) {
            result.put("description", description);
        }
        if ("array".equals(type)) {
            String itemType = String.valueOf(field.containsKey("itemsType") ? field.get("itemsType") : "object");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", itemType);
            if ("object".equals(itemType)) item.put("children", children(field));
            result.put("items", schema(item));
        } else if ("object".equals(type)) {
            Map<String, Object> properties = new LinkedHashMap<>();
            for (Object child : children(field)) {
                if (child instanceof Map<?, ?> property
                        && property.get("name") instanceof String name
                        && !name.isBlank()) {
                    properties.put(name, schema(property));
                }
            }
            result.put("properties", properties);
            result.put("required", List.copyOf(properties.keySet()));
            result.put("additionalProperties", false);
        }
        return result;
    }

    private static List<?> children(Map<?, ?> field) {
        return field.get("children") instanceof List<?> list ? list : List.of();
    }
}
