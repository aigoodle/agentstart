package io.aigoodle.plugin;

import java.util.List;
import java.util.Map;

/** 可选的租户目录扩展。每次读取面板时返回插件 ID 到附加入口的映射，例如从数据库查询。 */
@FunctionalInterface
public interface PluginWorkflowNodeSource {
    Map<String, List<PluginWorkflowNode>> load(String tenantId);
}
