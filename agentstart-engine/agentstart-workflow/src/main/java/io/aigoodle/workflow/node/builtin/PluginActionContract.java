package io.aigoodle.workflow.node.builtin;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.ConnectorCapability;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.registry.ConnectorRegistry;
import io.aigoodle.workflow.graph.NodeDef;
import java.util.Map;

/** 只读取已注册动作。工作流模块不依赖插件实现、UI 入口或租户目录存储。 */
final class PluginActionContract {
    private PluginActionContract() {}

    static void validate(NodeDef node, boolean inIteration, ConnectorRegistry registry) {
        boolean registered = node.get("workflowNodeId") != null;
        boolean pluginAction = "plugin".equals(node.getString("provider"))
                && !"CHANNEL_MESSAGE".equalsIgnoreCase(node.getString("connectorMode"));
        if (!registered && (!inIteration || !pluginAction)) return;
        if (registry == null) {
            if (registered) throw invalid(node, "插件注册表不可用");
            return;
        }
        String pluginId = node.getString("connectorId", "").trim();
        if (pluginId.isEmpty() || !pluginAction) throw invalid(node, "插件标识或调用方式无效");
        var plugin = registry.snapshot().definitions().get(new ConnectorKey("plugin", pluginId));
        if (plugin == null) throw invalid(node, "插件未注册：" + pluginId);
        var action = plugin.actions().stream()
                .filter(candidate -> candidate.id().equals(node.getString("actionId"))
                        && candidate.capabilities().contains(ConnectorCapability.ACTION))
                .findFirst()
                .orElseThrow(() -> invalid(node, "插件功能已下线或不存在"));
        if (inIteration && "ASYNC".equals(action.metadata().get("executionMode")))
            throw new PlatformException("nested_async_not_supported", "循环或数组分支不支持异步插件节点「" + node.getId() + "」", null);
        if (!registered) return;

        // 这里只检查必填参数是否有来源。上游变量在运行时解析后再由插件做完整 Schema 校验。
        var schema = JsonUtils.readTree(action.inputSchema());
        var inputs = node.get("inputs") instanceof Map<?, ?> values ? values : Map.of();
        for (var field : schema.path("required")) {
            String key = field.asText();
            if (inputs.containsKey(key)) continue;
            if (key.equals(node.getString("inputField", "input"))
                    && !node.getString("inputText", "").isBlank()) continue;
            if ("model".equals(key) && node.get("modelSelector") != null) continue;
            throw invalid(
                    node,
                    "缺少必填参数："
                            + schema.path("properties").path(key).path("title").asText(key));
        }
    }

    private static PlatformException invalid(NodeDef node, String message) {
        return new PlatformException("invalid_plugin_action", "插件节点「" + node.getId() + "」" + message, null);
    }
}
