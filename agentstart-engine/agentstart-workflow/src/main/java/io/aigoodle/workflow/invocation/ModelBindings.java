package io.aigoodle.workflow.invocation;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.aigoodle.workflow.invocation.InvocationContract.*;

/** Compiles selectors against the actual START id. Only one model source may control a node. */
final class ModelBindings {
    private ModelBindings() {}

    static Map<String, List<NodeDef>> collect(WorkflowGraph graph, NodeDef start) {
        var consumers = new LinkedHashMap<String, List<NodeDef>>();
        for (NodeDef node : graph.getNodes()) {
            if (node.getData() == null || node.get("modelSelector") == null) continue;
            if (!(node.get("modelSelector") instanceof List<?> path) || path.size() != 2
                    || !start.getId().equals(path.getFirst()) || !(path.getLast() instanceof String field)
                    || field.isBlank()) throw invalid("节点 " + node.getId() + " 必须引用开始节点的模型变量");
            validateSource(node);
            consumers.computeIfAbsent(field, ignored -> new ArrayList<>()).add(node);
        }
        return consumers;
    }

    static String type(NodeDef node) {
        return switch (node.getType()) {
            case LLM -> "LLM";
            case AGENT -> "INLINE".equals(node.getString("agentSource", "INLINE")) ? "LLM" : "";
            case VIDEO_GENERATION -> "VIDEO";
            case CONNECTOR -> {
                if (!"plugin".equals(node.getString("provider"))
                        || "CHANNEL_MESSAGE".equalsIgnoreCase(node.getString("connectorMode"))) yield "";
                String action = node.getString("actionId", "");
                if ("media.audio".equals(node.getString("connectorId"))) {
                    yield switch (action) {
                        case "synthesize" -> "TTS";
                        case "transcribe" -> "SPEECH2TEXT";
                        default -> "";
                    };
                }
                if (!"generate".equals(action)) yield "";
                yield switch (node.getString("connectorId", "")) {
                    case "media.image" -> "IMAGE";
                    case "media.video" -> "VIDEO";
                    default -> "";
                };
            }
            default -> "";
        };
    }

    private static void validateSource(NodeDef node) {
        String prefix = "节点 " + node.getId();
        if (type(node).isEmpty()) throw invalid(prefix + " 不支持引用开始节点选择模型");
        for (String key : List.of("modelId", "modelName", "modelProvider", "providerName", "apiKeySelector")) {
            if (present(node.get(key))) throw invalid(prefix + " 不能同时配置固定模型和模型变量");
        }
        if (node.getType() == NodeType.AGENT && present(node.get("provider")))
            throw invalid(prefix + " 不能同时指定 Agent 供应商和模型变量");
        Object model = node.get("model");
        if (model instanceof Map<?, ?> map) {
            for (var item : map.entrySet()) {
                boolean setting = node.getType() == NodeType.LLM || node.getType() == NodeType.AGENT;
                if (setting && ("completionParams".equals(item.getKey()) || "completion_params".equals(item.getKey())))
                    continue;
                if (present(item.getValue())) throw invalid(prefix + " 不能同时配置固定模型和模型变量");
            }
        } else if (present(model)) throw invalid(prefix + " 不能同时配置固定模型和模型变量");
        Object parameters = node.get("parameters");
        if (node.getType() == NodeType.CONNECTOR) {
            var inputs = object(node.get("inputs"), prefix + " 的 inputs");
            if (present(inputs.get("model")) || "model".equals(node.get("inputField"))
                    || "parameters".equals(node.get("inputField")))
                throw invalid(prefix + " 的模型输入不能被其他配置覆盖");
            parameters = inputs.get("parameters");
        }
        if ("VIDEO".equals(type(node)) && parameters != null
                && object(parameters, prefix + " 的 parameters").containsKey("videoModelId"))
            throw invalid(prefix + " 不能同时配置 videoModelId 和模型变量");
    }

    private static boolean present(Object value) {
        return value != null && !(value instanceof String s && s.isBlank())
                && !(value instanceof Map<?, ?> map && map.isEmpty());
    }

    static WorkflowGraph bind(WorkflowGraph graph, List<Candidate> candidates, Map<String, Object> normalized) {
        // The durable run stores only this execution copy. Never put a policy in the input pool or checkpoint.
        WorkflowGraph run = JsonUtils.convert(graph, WorkflowGraph.class);
        run.startNode().getData().remove("invocation");
        var selected = new LinkedHashMap<String, Candidate>();
        for (var candidate : candidates) {
            if (candidate.key().equals(normalized.get(candidate.field()))) selected.put(candidate.field(), candidate);
        }
        for (NodeDef node : run.getNodes()) {
            if (node.getData() == null || !(node.getData().remove("modelSelector") instanceof List<?> selector)) continue;
            String field = (String) selector.getLast();
            var candidate = selected.get(field);
            if (candidate == null) throw parameter(field, "请选择允许使用的模型");
            var model = new LinkedHashMap<>(candidate.ref());
            if (node.getType() == NodeType.CONNECTOR) {
                var inputs = new LinkedHashMap<>(object(node.get("inputs"), "inputs"));
                inputs.put("model", model);
                node.with("inputs", inputs);
            } else {
                if (node.get("model") instanceof Map<?, ?> previous) {
                    for (String key : List.of("completionParams", "completion_params"))
                        if (previous.get(key) instanceof Map<?, ?> settings) model.put(key, settings);
                }
                node.with("model", model);
            }
            node.with("invocationBound", true);
        }
        run.reindex();
        return run;
    }
}
