package io.aigoodle.tool.adapter;

import io.agentscope.core.message.*;
import io.agentscope.core.tool.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolMetadata;
import java.util.Map;

/** Makes SDK annotation tools visible to the platform catalog and its execution policies. */
public final class AgentScopeToolDefinition implements ToolDefinition, ToolMetadata {
    private final AgentTool tool;

    public AgentScopeToolDefinition(AgentTool tool) {
        this.tool = tool;
    }

    public String name() {
        return tool.getName();
    }

    public String description() {
        return tool.getDescription();
    }

    public String inputSchema() {
        return JsonUtils.toJson(tool.getParameters());
    }

    public Object execute(Map<String, Object> arguments) {
        var call = ToolUseBlock.builder()
                .id(java.util.UUID.randomUUID().toString())
                .name(name())
                .input(arguments)
                .build();
        var result = tool.callAsync(ToolCallParam.builder()
                        .toolUseBlock(call)
                        .input(arguments)
                        .build())
                .block();
        if (result == null) throw new IllegalStateException("AgentScope tool returned no result");
        String text = result.getOutput().stream()
                .filter(TextBlock.class::isInstance)
                .map(TextBlock.class::cast)
                .map(TextBlock::getText)
                .collect(java.util.stream.Collectors.joining("\n"));
        if (result.getState() == ToolResultState.ERROR) throw new IllegalStateException(text);
        try {
            return JsonUtils.mapper().readValue(text, Object.class);
        } catch (java.io.IOException notJson) {
            return text;
        }
    }

    public Map<String, Object> metadata() {
        return Map.of("source", "annotation", "category", "system", "custom", false, "runtime", "AGENTSCOPE");
    }
}
