package io.aigoodle.runtime.agentscope;

import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.tool.execution.ToolExecutionContext;
import java.util.Objects;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Sends SDK tool calls through the platform gateway with the captured caller identity. */
public final class GovernedAgentScopeTool extends ToolBase {
    private final ToolRegistry registry;
    private final CurrentUser principal;
    private final ToolExecutionContext context;
    private final Runnable beforeExecution;
    private final io.aigoodle.telemetry.api.TraceContext parent =
            io.aigoodle.telemetry.api.ObservationContext.current();

    public GovernedAgentScopeTool(
            ToolRegistry registry, String name, CurrentUser principal, ToolExecutionContext context) {
        this(registry, name, principal, context, () -> {});
    }

    GovernedAgentScopeTool(
            ToolRegistry registry,
            String name,
            CurrentUser principal,
            ToolExecutionContext context,
            Runnable beforeExecution) {
        super(ToolBase.builder()
                .name(name)
                .description(registry.description(name))
                .inputSchema(JsonUtils.parseMap(registry.inputSchema(name)))
                .concurrencySafe(false));
        this.registry = Objects.requireNonNull(registry, "registry");
        this.principal = principal;
        this.context = Objects.requireNonNull(context, "context");
        this.beforeExecution = Objects.requireNonNull(beforeExecution, "beforeExecution");
        if (principal != null && !Objects.equals(principal.getTenantId(), context.tenantId())) {
            throw new SecurityException("Tool tenant does not match the captured caller");
        }
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam parameter) {
        return Mono.fromCallable(() -> UserContextHolder.callAs(principal, () -> {
                    try (var trace = io.aigoodle.telemetry.api.ObservationContext.open(parent)) {
                        beforeExecution.run();
                        var metadata = new java.util.LinkedHashMap<>(context.metadata());
                        if (parameter.getToolUseBlock().getId() != null)
                            metadata.put(
                                    "tool_call_id", parameter.getToolUseBlock().getId());
                        if (registry.get(getName()) instanceof io.aigoodle.tool.mcp.McpToolDefinition)
                            metadata.put("agentstart.nativeMcpResult", true);
                        var invocation = new ToolExecutionContext(
                                context.executionId(),
                                context.tenantId(),
                                context.ownerId(),
                                context.conversationId(),
                                metadata);
                        Object result = registry.execute(getName(), parameter.getInput(), invocation);
                        if (result instanceof io.modelcontextprotocol.spec.McpSchema.CallToolResult mcp) {
                            var converted = io.agentscope.core.tool.mcp.McpContentConverter.convertCallToolResult(mcp);
                            var output = new java.util.ArrayList<>(converted.getOutput());
                            if (!registry.resultGuidance(getName()).isBlank())
                                output.add(TextBlock.builder()
                                        .text(registry.resultGuidance(getName()))
                                        .build());
                            return new ToolResultBlock(
                                            parameter.getToolUseBlock().getId(), getName(), output)
                                    .withState(converted.getState())
                                    .withMetadata(converted.getMetadata());
                        }
                        Object presented = registry.presentResult(getName(), result);
                        String text = presented instanceof String value ? value : JsonUtils.toJson(presented);
                        return ToolResultBlock.of(
                                parameter.getToolUseBlock().getId(),
                                getName(),
                                TextBlock.builder()
                                        .text(text == null ? "null" : text)
                                        .build());
                    }
                }))
                .subscribeOn(Schedulers.boundedElastic());
    }
}
