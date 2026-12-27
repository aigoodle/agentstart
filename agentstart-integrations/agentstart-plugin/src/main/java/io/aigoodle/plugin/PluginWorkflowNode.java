package io.aigoodle.plugin;

import io.aigoodle.connector.ConnectorActionDefinition;
import java.util.List;
import java.util.Map;

/** 流程入口只引用本插件的动作。第一个动作为初始选择，预设只用于单动作入口。 */
public record PluginWorkflowNode(
        String id,
        String title,
        String description,
        String icon,
        List<String> actionIds,
        Map<String, Object> defaults) {
    public PluginWorkflowNode {
        if (id == null || !id.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}"))
            throw new IllegalArgumentException("无效的流程节点标识：" + id);
        if (title == null || title.isBlank()) throw new IllegalArgumentException("流程节点缺少标题：" + id);
        icon = icon == null || !icon.matches("[a-z][a-z0-9-]{0,40}") ? "connector" : icon;
        actionIds = actionIds == null ? List.of() : List.copyOf(actionIds);
        if (actionIds.isEmpty() || actionIds.stream().distinct().count() != actionIds.size())
            throw new IllegalArgumentException("流程节点动作不能为空或重复：" + id);
        defaults = defaults == null ? Map.of() : Map.copyOf(defaults);
        if (!defaults.isEmpty() && actionIds.size() != 1)
            throw new IllegalArgumentException("多动作节点请在各自的 inputSchema 设置默认值：" + id);
    }

    static List<PluginWorkflowNode> normalize(List<PluginWorkflowNode> nodes, List<ConnectorActionDefinition> actions) {
        // 未声明独立入口时，兼容旧版每个动作一个 workflowNode 的写法。
        if (nodes == null || nodes.isEmpty()) {
            nodes = actions.stream()
                    .filter(action -> action.metadata().get("workflowNode") instanceof Map)
                    .map(PluginWorkflowNode::legacy)
                    .toList();
        }
        var ids = new java.util.HashSet<String>();
        var available = actions.stream().map(ConnectorActionDefinition::id).toList();
        for (var node : nodes) {
            if (!ids.add(node.id()) || !available.containsAll(node.actionIds()))
                throw new IllegalArgumentException("流程节点重复或引用未知动作：" + node.id());
        }
        return List.copyOf(nodes);
    }

    private static PluginWorkflowNode legacy(ConnectorActionDefinition action) {
        var settings = (Map<?, ?>) action.metadata().get("workflowNode");
        return new PluginWorkflowNode(
                action.id(),
                settings.get("title") instanceof String title ? title : action.name(),
                settings.get("description") instanceof String description ? description : action.description(),
                settings.get("icon") instanceof String icon ? icon : null,
                List.of(action.id()),
                Map.of());
    }
}
