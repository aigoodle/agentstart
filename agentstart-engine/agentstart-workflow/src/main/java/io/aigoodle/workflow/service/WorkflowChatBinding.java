package io.aigoodle.workflow.service;

import io.aigoodle.agent.api.ChatArtifactTurn;
import io.aigoodle.agent.api.ChatOverrides;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Bind one freshly decoded graph before any node, including a side-effecting node, runs. */
final class WorkflowChatBinding {
    private WorkflowChatBinding() {}

    static void apply(WorkflowGraph graph, ChatOverrides overrides) {
        apply(graph, overrides, null);
    }

    static void apply(WorkflowGraph graph, ChatOverrides overrides, ChatArtifactTurn turn) {
        if (overrides != null && (!overrides.history().isEmpty() || overrides.hasSettings())) {
            var targets = graph.getNodes().stream().filter(node -> acceptsChat(node, false)).toList();
            if (targets.size() != 1)
                throw new PlatformException("invalid_parameter", "多轮消息和生成参数要求流程中有且仅有一个非结构化的 LLM 或本地 Agent 节点", null);
            targets.getFirst().setChatOverrides(overrides);
        }
        if (turn == null) return;

        var models = graph.getNodes().stream()
                .filter(n -> n.getType() == NodeType.LLM || n.getType() == NodeType.AGENT)
                .toList();
        var references = replySources(graph);
        var replies = models.stream().filter(n -> references.contains(n.getId())).toList();
        var candidates = replies.isEmpty() ? models : replies;
        if (!candidates.isEmpty() && candidates.stream().allMatch(WorkflowChatBinding::structuredReply)) {
            turn.disableProjection();
            return;
        }
        // An AUTO handoff only passes this hook to its selected local target, never to its router or peer.
        var targets = candidates.stream()
                .filter(node -> !structuredReply(node) && acceptsChat(node, true))
                .toList();
        if (targets.size() == 1) targets.getFirst().setChatArtifactTurn(turn);
        else turn.disableRecall();
    }

    private static final Pattern OUTPUT = Pattern.compile(
            "\\{\\{#\\s*([a-zA-Z0-9_-]+)\\.(?:text|struct|json)(?:[.\\[][a-zA-Z0-9_\\-.\\[\\]]*)?\\s*#}}");

    /** Only direct reply bindings count. Never infer a target from unrelated prompts or node order. */
    private static Set<String> replySources(WorkflowGraph graph) {
        Set<String> answers = new HashSet<>();
        Map<String, Object> outputs = new HashMap<>();
        for (var node : graph.getNodes()) {
            if (node.getType() == NodeType.ANSWER)
                references(node.getString("answer", node.getString("template", "")), answers);
            if (node.getType() != NodeType.END) continue;
            if (node.get("outputs") instanceof Map<?, ?> configured)
                configured.forEach((key, value) -> outputs.put(String.valueOf(key), value));
            if (!(node.get("output") instanceof List<?> fields)) continue;
            for (var item : fields) {
                if (!(item instanceof Map<?, ?> field) || field.get("name") == null) continue;
                Object path = field.get("variableSelector");
                if (path == null) path = field.get("variable_selector");
                outputs.put(field.get("name").toString(),
                        path instanceof List<?> parts && !parts.isEmpty() ? parts : field.get("value"));
            }
        }
        if (!answers.isEmpty()) return answers;
        // WorkflowRunResult.answer() prefers a named reply over auxiliary END fields.
        for (String name : List.of("answer", "text", "output", "result")) {
            if (outputs.get(name) == null) continue;
            references(outputs.get(name), answers);
            return answers;
        }
        outputs.values().forEach(value -> references(value, answers));
        return answers;
    }

    private static void references(Object value, Set<String> result) {
        if (value instanceof List<?> parts && parts.size() >= 2
                && List.of("text", "struct", "json").contains(String.valueOf(parts.get(1))))
            result.add(String.valueOf(parts.getFirst()));
        if (!(value instanceof String text)) return;
        var matcher = OUTPUT.matcher(text);
        while (matcher.find()) result.add(matcher.group(1));
    }

    private static boolean structuredReply(NodeDef node) {
        Object format = node.get("responseFormat");
        if (format instanceof Map<?, ?> map) format = map.get("type");
        return structured(node) || "json_object".equals(format) || "json_schema".equals(format);
    }

    private static boolean structured(NodeDef node) {
        return node.get("structOutputEnabled") == null
                ? node.getType() == NodeType.LLM && node.get("structOutput") != null
                : Boolean.parseBoolean(node.getString("structOutputEnabled"));
    }

    private static boolean acceptsChat(NodeDef node, boolean allowAuto) {
        if (structured(node)) return false;
        return switch (node.getType()) {
            case LLM -> true;
            case AGENT -> !"PLUGIN".equalsIgnoreCase(node.getString("runtimeType"))
                    && switch (node.getString("agentSource", "INLINE")) {
                        case "INLINE", "PUBLISHED" -> true;
                        case "AUTO" -> allowAuto;
                        default -> false;
                    };
            default -> false;
        };
    }
}
