package io.aigoodle.workflow.engine;

import com.networknt.schema.*;
import io.aigoodle.agent.api.AgentStrategyType;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.NodeDef;
import java.util.*;

public final class AgentNodeContract {
    private AgentNodeContract() {}

    public static final List<String> OUTPUTS = List.of(
            "text",
            "files",
            "file",
            "struct",
            "json",
            "usage",
            "steps",
            "agentRunId",
            "conversationId",
            "selectedAgent",
            "routeRunId",
            "taskId",
            "contextId");
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    public static AgentStrategyType strategy(String value) {
        return AgentStrategyType.valueOf(value.trim()
                .replace('-', '_')
                .toUpperCase(Locale.ROOT)
                .replaceFirst("^AGENT_", "")
                .replaceFirst("^MCP_FUNCTION_CALLING$", "FUNCTION_CALLING"));
    }

    public static void validate(NodeDef node) {
        String mode = node.getString("agentSource", "INLINE");
        check(node, Set.of("INLINE", "PUBLISHED", "A2A", "AUTO").contains(mode), "agentSource");
        if (mode.equals("PUBLISHED")) target(node, node.getData(), false);
        if (mode.equals("A2A")) target(node, node.getData(), true);
        if (mode.equals("AUTO")) {
            for (String field : List.of("url", "baseUrl", "bearerToken", "credentials", "headers"))
                check(node, !node.getData().containsKey(field), "server-managed " + field);
            check(
                    node,
                    node.get("candidates") instanceof List<?> list && !list.isEmpty() && list.size() <= 16,
                    "candidates");
            var seen = new HashSet<String>();
            for (Object raw : (List<?>) node.get("candidates")) {
                check(node, raw instanceof Map<?, ?>, "candidate");
                var item = (Map<?, ?>) raw;
                boolean remote = text(item.get("peerId"));
                target(node, item, remote);
                check(
                        node,
                        text(item.get("description"))
                                && item.get("description").toString().length() <= 1000,
                        "candidate description");
                check(
                        node,
                        seen.add((remote ? "remote:" : "app:") + item.get(remote ? "peerId" : "appId")),
                        "duplicate candidate");
            }
        }
        if (node.get("tools") != null) {
            check(node, node.get("tools") instanceof List<?>, "tools must be an array");
            Set<String> names = new HashSet<>();
            for (Object value : (List<?>) node.get("tools")) {
                Object name = value;
                if (value instanceof Map<?, ?> entry) {
                    name = text(entry.get("name")) ? entry.get("name") : entry.get("toolName");
                    check(
                            node,
                            entry.get("enabled") == null || entry.get("enabled") instanceof Boolean,
                            "tool.enabled");
                    check(
                            node,
                            entry.get("presetParameters") == null || entry.get("presetParameters") instanceof Map<?, ?>,
                            "presetParameters");
                }
                check(node, text(name) && names.add(name.toString()), "tools.name");
            }
        }
        for (String key : List.of("delegateAgentIds", "approvalRequiredTools"))
            if (node.get(key) != null)
                check(
                        node,
                        node.get(key) instanceof List<?> names && names.stream().allMatch(AgentNodeContract::text),
                        key);
        try {
            strategy(node.getString("strategy", node.getString("agentStrategy", "REACT")));
        } catch (IllegalArgumentException e) {
            check(node, false, "strategy");
        }
        for (String key : List.of(
                "maxIterations",
                "memoryWindow",
                "maxModelCalls",
                "maxToolCalls",
                "maxTotalTokens",
                "timeoutSeconds",
                "timeoutMillis",
                "approvalTimeoutSeconds")) {
            if (node.get(key) == null) continue;
            long n;
            try {
                n = Long.parseLong(node.getString(key));
            } catch (NumberFormatException e) {
                throw invalid(node, key);
            }
            check(
                    node,
                    n >= (key.equals("maxIterations") || key.equals("memoryWindow") ? 1 : 0)
                            && (key.equals("maxTotalTokens") || n <= Integer.MAX_VALUE),
                    key);
        }
        if (Boolean.TRUE.equals(node.get("structOutputEnabled"))) schema(node);
    }

    private static void target(NodeDef node, Map<?, ?> target, boolean remote) {
        for (String field : List.of("url", "baseUrl", "bearerToken", "credentials", "headers"))
            check(node, !target.containsKey(field), "server-managed " + field);
        if (remote)
            check(
                    node,
                    text(target.get("peerId")) && !text(target.get("appId")) && !text(target.get("versionId")),
                    "peerId");
        else
            check(
                    node,
                    text(target.get("appId")) && text(target.get("versionId")) && !text(target.get("peerId")),
                    "appId + versionId");
    }

    private static boolean text(Object value) {
        return value instanceof String s && !s.isBlank();
    }

    public static Schema schema(NodeDef node) {
        Object raw = node.get("structOutput");
        check(
                node,
                raw instanceof Map<?, ?> map && ("object".equals(map.get("type")) || "array".equals(map.get("type"))),
                "structOutput");
        localSchema(node, raw);
        return SCHEMAS.getSchema(JsonUtils.toJson(raw), InputFormat.JSON);
    }

    private static void localSchema(NodeDef node, Object value) {
        if (value instanceof Map<?, ?> fields)
            fields.forEach((k, v) -> {
                check(
                        node,
                        !Set.of("$ref", "$dynamicRef", "$recursiveRef", "$id", "$schema")
                                .contains(k),
                        "inline schema required");
                localSchema(node, v);
            });
        if (value instanceof List<?> list) list.forEach(v -> localSchema(node, v));
    }

    private static void check(NodeDef node, boolean ok, String field) {
        if (!ok) throw invalid(node, field);
    }

    private static PlatformException invalid(NodeDef node, String field) {
        return new PlatformException("invalid_agent_config", "Agent " + node.getId() + ": invalid " + field, null);
    }
}
