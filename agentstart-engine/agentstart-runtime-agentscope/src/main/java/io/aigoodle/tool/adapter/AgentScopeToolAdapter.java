package io.aigoodle.tool.adapter;

import io.agentscope.core.message.*;
import io.agentscope.core.tool.*;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.execution.ToolExecutionContextProvider;
import io.aigoodle.tool.execution.ToolExecutionGateway;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Publishes a platform definition as a native SDK tool, retaining the governance gateway. */
public final class AgentScopeToolAdapter extends ToolBase {
    private final ToolDefinition tool;
    private final ToolExecutionGateway gateway;
    private final ToolExecutionContextProvider contexts;

    public AgentScopeToolAdapter(ToolDefinition tool) {
        this(tool, ToolExecutionGateway.direct(), ToolExecutionContextProvider.anonymous());
    }

    public AgentScopeToolAdapter(
            ToolDefinition tool, ToolExecutionGateway gateway, ToolExecutionContextProvider contexts) {
        super(ToolBase.builder()
                .name(tool.name())
                .description(tool.description())
                .inputSchema(JsonUtils.parseMap(tool.inputSchema()))
                .concurrencySafe(false));
        this.tool = tool;
        this.gateway = gateway;
        this.contexts = contexts;
    }

    public Mono<ToolResultBlock> callAsync(ToolCallParam parameter) {
        var identity = contexts.currentContext();
        var principal = UserContextHolder.get();
        var parent = io.aigoodle.telemetry.api.ObservationContext.current();
        return Mono.fromCallable(() -> UserContextHolder.callAs(principal, () -> {
                    try (var scope = io.aigoodle.telemetry.api.ObservationContext.open(parent)) {
                        var invocation = identity;
                        if (tool instanceof io.aigoodle.tool.mcp.McpToolDefinition) {
                            var metadata = new java.util.LinkedHashMap<>(identity.metadata());
                            metadata.put("agentstart.nativeMcpResult", true);
                            invocation = new io.aigoodle.tool.execution.ToolExecutionContext(
                                    identity.executionId(),
                                    identity.tenantId(),
                                    identity.ownerId(),
                                    identity.conversationId(),
                                    metadata);
                        }
                        Object value = gateway.execute(tool, parameter.getInput(), invocation);
                        if (value instanceof io.modelcontextprotocol.spec.McpSchema.CallToolResult mcp) {
                            var converted = io.agentscope.core.tool.mcp.McpContentConverter.convertCallToolResult(mcp);
                            return new ToolResultBlock(
                                            parameter.getToolUseBlock().getId(), getName(), converted.getOutput())
                                    .withState(converted.getState())
                                    .withMetadata(converted.getMetadata());
                        }
                        String text = value instanceof String result ? result : JsonUtils.toJson(value);
                        return ToolResultBlock.of(
                                parameter.getToolUseBlock().getId(),
                                getName(),
                                TextBlock.builder()
                                        .text(text == null ? "" : text)
                                        .build());
                    }
                }))
                .subscribeOn(Schedulers.boundedElastic());
    }
}
