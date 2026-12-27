package io.aigoodle.plugin.runtime;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.ConnectorCapability;
import io.aigoodle.plugin.PluginManifest;
import io.aigoodle.plugin.PluginWorkflowNode;
import io.aigoodle.plugin.PluginWorkflowNodeSource;
import java.util.*;

/** 只把编排需要的契约投影到设计器；连接配置、宿主授权和任意插件元数据不出现在这里。 */
public final class PluginWorkflowCatalog {
    public record Action(
            String id,
            String name,
            String description,
            String inputSchema,
            String outputSchema,
            String timeout,
            String riskLevel,
            Map<String, Object> metadata) {}

    public record Entry(
            String pluginId,
            String pluginName,
            String version,
            String id,
            String title,
            String description,
            String icon,
            Map<String, Object> defaults,
            List<Action> actions) {}

    private record Key(String pluginId, String nodeId) {}

    private final Map<String, PluginManifest> plugins = new HashMap<>();
    private final Map<Key, Entry> builtins = new LinkedHashMap<>();
    private final List<PluginWorkflowNodeSource> sources;

    public PluginWorkflowCatalog(List<PluginManifest> manifests, List<PluginWorkflowNodeSource> sources) {
        this.sources = List.copyOf(sources);
        for (var plugin : manifests) {
            if (plugins.putIfAbsent(plugin.id(), plugin) != null)
                throw new IllegalArgumentException("插件重复：" + plugin.id());
            register(builtins, plugin.id(), plugin.workflowNodes());
        }
    }

    public List<Entry> list(String tenantId) {
        var entries = new LinkedHashMap<>(builtins);
        // 每次请求独立合并，禁止租户配置污染全局快照。
        for (var source : sources)
            source.load(tenantId).forEach((pluginId, nodes) -> register(entries, pluginId, nodes));
        return entries.values().stream()
                .sorted(Comparator.comparing(Entry::pluginId).thenComparing(Entry::id))
                .toList();
    }

    private void register(Map<Key, Entry> entries, String pluginId, List<PluginWorkflowNode> nodes) {
        var plugin = plugins.get(pluginId);
        if (plugin == null) throw new IllegalArgumentException("流程节点引用未注册插件：" + pluginId);
        for (var node : nodes) {
            var actions =
                    node.actionIds().stream().map(id -> action(plugin, id)).toList();
            validateDefaults(node, actions.getFirst());
            var key = new Key(pluginId, node.id());
            var entry = new Entry(
                    pluginId,
                    plugin.name(),
                    plugin.version(),
                    node.id(),
                    node.title(),
                    node.description() == null ? actions.getFirst().description() : node.description(),
                    node.icon(),
                    node.defaults(),
                    actions);
            if (entries.putIfAbsent(key, entry) != null) throw new IllegalArgumentException("流程节点重复：" + key);
        }
    }

    private static Action action(PluginManifest plugin, String id) {
        var action = plugin.actions().stream()
                .filter(candidate -> candidate.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知插件动作：" + plugin.id() + "/" + id));
        if (!action.capabilities().contains(ConnectorCapability.ACTION))
            throw new IllegalArgumentException("流程节点只能引用可执行动作：" + id);
        var metadata = new LinkedHashMap<String, Object>();
        for (var key : List.of("uiSchema", "executionMode", "useDefaultConnection")) {
            if (action.metadata().containsKey(key))
                metadata.put(key, action.metadata().get(key));
        }
        if (action.metadata().get("taskTimeoutSeconds") instanceof Number timeout)
            metadata.put("taskTimeoutSeconds", timeout);
        else if (action.metadata().get("workflowNode") instanceof Map<?, ?> legacy
                && legacy.get("taskTimeoutSeconds") instanceof Number timeout)
            metadata.put("taskTimeoutSeconds", timeout);
        return new Action(
                id,
                action.name(),
                action.description(),
                action.inputSchema(),
                action.outputSchema(),
                action.timeout() == null ? null : action.timeout().toString(),
                action.riskLevel().name(),
                Map.copyOf(metadata));
    }

    private static void validateDefaults(PluginWorkflowNode node, Action action) {
        if (node.defaults().isEmpty()) return;
        var properties = JsonUtils.readTree(action.inputSchema()).path("properties");
        var uiFields = JsonUtils.mapper()
                .valueToTree(action.metadata().get("uiSchema"))
                .path("fields");
        node.defaults().forEach((name, value) -> {
            var field = properties.path(name);
            if (!field.isObject()
                    || field.path("writeOnly").asBoolean()
                    || "password".equals(field.path("format").asText())
                    || "password".equals(uiFields.path(name).path("widget").asText())
                    || Set.of("__proto__", "prototype", "constructor").contains(name))
                throw new IllegalArgumentException("不允许的节点预设字段：" + name);
            // 预设只允许普通标量；变量引用必须由流程作者显式配置。
            var literal = JsonUtils.mapper().valueToTree(value);
            if (!literal.isValueNode() || literal.asText().contains("{{"))
                throw new IllegalArgumentException("节点预设只允许静态值：" + name);
            PluginSchemas.validatePreset(field, value);
        });
    }
}
