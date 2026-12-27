package io.aigoodle.workflow.node.builtin;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.engine.AgentNodeContract;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutionMode;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.variable.VariableResolver;
import java.util.List;
import java.util.Map;

/** Workflow adapter for the complete agent runtime (strategy, tools, HITL and memory). */
public class AgentNodeExecutor implements NodeExecutor {
    private final AgentRuntime agentRuntime;
    private final ModelService modelService;
    private final AgentHandoff handoff;

    public AgentNodeExecutor(AgentRuntime agentRuntime) {
        this(agentRuntime, null);
    }

    public AgentNodeExecutor(AgentRuntime agentRuntime, ModelService modelService) {
        this(agentRuntime, modelService, null);
    }

    public AgentNodeExecutor(AgentRuntime agentRuntime, ModelService modelService, AgentHandoff handoff) {
        this.handoff = handoff;
        this.agentRuntime = agentRuntime;
        this.modelService = modelService;
    }

    @Override
    public NodeType type() {
        return NodeType.AGENT;
    }

    @Override
    public NodeExecutionMode executionMode(NodeDef node) {
        return NodeExecutionMode.SIDE_EFFECT;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        context.throwIfCancelled();
        try {
            AgentNodeContract.validate(node);
            String query = VariableResolver.render(
                    firstNonBlank(node.getString("query"), prompt(node.get("userPrompt"), null), "{{#sys.query#}}"),
                    context.getPool());
            var saved = context.getPool().namespace(node.getId());
            String savedRun = string(saved.get("_agentRunId"));
            Object resume = saved.get("_resume");
            AgentResponse response;
            io.aigoodle.workflow.node.WorkflowWaitRequest remoteWait = null;
            var caller = io.aigoodle.common.context.UserContextHolder.get();
            if (caller == null)
                caller = io.aigoodle.common.context.CurrentUser.builder()
                        .tenantId(firstNonBlank(context.getTenantId(), "default"))
                        .userId(context.getUserId())
                        .build();
            var principal = caller;
            if (savedRun != null) {
                if (resume == null) {
                    // A sibling was approved. Keep this run suspended without another model call.
                    if (!(saved.get("_agentPendingApprovals") instanceof List<?> pending) || pending.isEmpty())
                        return NodeResult.permanentFailure(
                                "AGENT_RECOVERY_REQUIRED", "Check existing Agent run before retrying");
                    var paused = new AgentResponse()
                            .awaitApprovals(pending.stream()
                                    .map(value -> JsonUtils.convert(value, AgentResponse.PendingApproval.class))
                                    .toList());
                    paused.setRunId(savedRun);
                    return waitForApproval(node, context, paused, 0, string(saved.get("_agentExpiresAt")));
                }
                var command = resumeCommand(resume, saved);
                response = io.aigoodle.common.context.UserContextHolder.callAs(
                        principal, () -> agentRuntime.resume(savedRun, command));
                saved.remove("_resume");
                saved.remove("_agentExpiresAt");
                saved.remove("_agentPendingApprovals");
                saved.remove("pendingApprovals");
            } else {
                java.util.function.Consumer<String> tokenSink = context.getChatSink() != null
                                && !context.isAnswerOwnsStream()
                                && context.getChatSink().isStreaming()
                                && !Boolean.TRUE.equals(node.get("structOutputEnabled"))
                                && booleanValue(node.get("streamOutput"), false)
                        ? context.getChatSink()::push
                        : null;
                var dispatch = io.aigoodle.common.context.UserContextHolder.callAs(principal, () -> {
                    long timeout = node.getInt("timeoutMillis", 0);
                    if (timeout <= 0) timeout = node.getInt("timeoutSeconds", 0) * 1000L;
                    var request = AgentRequest.builder()
                            .query(query)
                            .chatOverrides(node.getChatOverrides())
                            .chatArtifactTurn(node.getChatArtifactTurn())
                            .conversationId(context.getConversationId())
                            .timeoutMillis(timeout > 0 ? timeout : null)
                            .variables(context.getInputs())
                            .onRunStarted(id -> context.bindAgent(node.getId(), "_agentRunId", id))
                            .build();
                    if (!"INLINE".equals(node.getString("agentSource", "INLINE"))) {
                        if (handoff == null) throw new IllegalArgumentException("Agent handoff service unavailable");
                        return handoff.execute(node, context, request, tokenSink, () -> definition(node, context));
                    }
                    var definition = definition(node, context);
                    return AgentHandoff.Dispatch.done(
                            tokenSink == null
                                    ? agentRuntime.run(definition, request)
                                    : agentRuntime.run(definition, request, null, tokenSink));
                });
                response = dispatch.response();
                remoteWait = dispatch.waitRequest();
            }
            var namespace = context.getPool().namespace(node.getId());
            if (namespace.get("_routeUsage") != null)
                response.addUsage(JsonUtils.convert(namespace.get("_routeUsage"), AgentUsage.class));
            if (response.getRunId() != null) context.getPool().put(node.getId(), "_agentRunId", response.getRunId());
            long reported = saved.get("_agentTokensReported") instanceof Number n ? n.longValue() : 0;
            long total = response.getUsage() == null ? 0 : response.getUsage().totalTokens();
            long newlyUsed = Math.max(0, total - reported);
            context.getPool().put(node.getId(), "_agentTokensReported", total);
            if (remoteWait != null)
                return NodeResult.waiting(remoteWait)
                        .output("taskId", namespace.get("taskId"))
                        .usage(newlyUsed, null);
            if (response.getStatus() == AgentResponse.Status.AWAITING_APPROVAL) {
                context.getPool().put(node.getId(), "_agentPendingApprovals", response.getPendingApprovals());
                String expires = node.getInt("approvalTimeoutSeconds", 0) > 0
                        ? java.time.Instant.now()
                                .plusSeconds(node.getInt("approvalTimeoutSeconds", 0))
                                .toString()
                        : null;
                context.getPool().put(node.getId(), "_agentExpiresAt", expires);
                return waitForApproval(node, context, response, newlyUsed, expires);
            }
            context.throwIfCancelled();
            if (response.getStatus() != AgentResponse.Status.COMPLETED) {
                return NodeResult.permanentFailure(
                                "AGENT_RUN_FAILED",
                                "Agent run ended with status " + response.getStatus() + ": " + response.getError())
                        .usage(newlyUsed, null);
            }
            var output = NodeResult.of("text", response.getText())
                    .output("conversationId", response.getConversationId())
                    .output("steps", response.getSteps())
                    .output("agentRunId", response.getRunId())
                    .output("usage", response.getUsage())
                    .usage(newlyUsed, null);
            output.setChatUsage(response.getUsage());
            for (String key : List.of("selectedAgent", "routeRunId", "taskId", "contextId"))
                if (namespace.get(key) != null) output.output(key, namespace.get(key));
            return AgentOutputs.complete(node, output, response);
        } catch (RuntimeException exception) {
            context.throwIfCancelled();
            var route = context.getPool().namespace(node.getId()).get("_routeUsage");
            long used = route == null
                    ? 0
                    : JsonUtils.convert(route, AgentUsage.class).totalTokens();
            return NodeResult.permanentFailure("AGENT_NODE_FAILED", "Agent node failed: " + exception.getMessage())
                    .usage(used, null);
        }
    }

    @Override
    public java.time.Duration defaultTimeout(NodeDef node, java.time.Duration fallback) {
        return node.getInt("timeoutSeconds", 0) > 0
                ? java.time.Duration.ofSeconds(node.getInt("timeoutSeconds", 0))
                : fallback;
    }

    @Override
    public boolean resumable(NodeDef node) {
        // A user-supplied key does not prove that the Agent's tools can safely be replayed.
        return false;
    }

    static boolean memoryEnabled(NodeDef node, ExecutionContext context) {
        return booleanValue(node.get("memoryEnabled"), true)
                && (!context.isIterationItem() || Boolean.TRUE.equals(node.get("shareIterationMemory")));
    }

    static Map<String, Object> outputSchema(NodeDef node) {
        return Boolean.TRUE.equals(node.get("structOutputEnabled"))
                ? JsonUtils.parseMap(JsonUtils.toJson(node.get("structOutput")))
                : null;
    }

    private AgentDefinition definition(NodeDef node, ExecutionContext context) {
        String runtimeType = node.getString("runtimeType", "AGENTSCOPE");

        java.util.Map<?, ?> modelConfig =
                node.get("model") instanceof java.util.Map<?, ?> map ? map : java.util.Map.of();
        if (Boolean.TRUE.equals(node.get("invocationBound"))) {
            context.withResourceTenant(() -> modelService.previewSelection(
                    context.resourceTenant(), io.aigoodle.model.enums.ModelType.LLM, modelConfig));
        }
        String provider = firstNonBlank(
                node.getString("modelProvider"),
                node.getString("provider"),
                string(modelConfig.get("modelProvider")),
                string(modelConfig.get("providerName")),
                string(modelConfig.get("provider")));
        String model = firstNonBlank(
                node.getString("modelName"),
                string(modelConfig.get("modelName")),
                node.get("model") instanceof String name ? name : null);
        if (provider == null || model == null) {
            var reference = NodeModelReference.from(node);
            if (reference != null && reference.identifiesProviderModel()) {
                provider = reference.provider();
                model = reference.modelName();
            } else if (reference != null
                    && reference.identifiesEntity()
                    && modelService != null
                    && !("chat".equals(reference.entityId()) && "chat".equals(modelConfig.get("modelId")))) {
                String modelId = reference.entityId();
                String runTenant = firstNonBlank(context.resourceTenant(), "default");
                ModelEntity entity = context.withResourceTenant(() -> modelService.require(runTenant, modelId));
                provider = entity.getProviderName();
                model = entity.getModelName();
            }
        }
        return AgentDefinition.builder()
                .id("workflow:"
                        + java.util.UUID.nameUUIDFromBytes((context.getAppId() + ":" + node.getId())
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .tenantId(firstNonBlank(context.getTenantId(), "default"))
                .resourceTenantId(context.resourceTenant())
                .name(firstNonBlank(node.getTitle(), node.getId()))
                .runtimeType(runtimeType)
                .runtimeRef(node.getString("runtimeRef"))
                .instructions(VariableResolver.render(
                        prompt(node.get("systemPrompt"), "You are a helpful assistant. Use tools when helpful."),
                        context.getPool()))
                .modelProvider(provider)
                .modelName(model)
                .strategy(AgentNodeContract.strategy(
                        firstNonBlank(node.getString("strategy"), node.getString("agentStrategy"), "react")))
                .toolNames(toolNames(node))
                .toolParameterPresets(
                        "AUTO".equals(node.getString("agentSource")) ? Map.of() : toolParameterPresets(node, context))
                .toolResultPresentations(toolResultPresentations(node))
                .toolSelectionConfigured(true)
                .skillIds(
                        "AUTO".equals(node.getString("agentSource"))
                                ? List.of()
                                : resourceReferences(node, "skillIds", context))
                .datasetIds(
                        "AUTO".equals(node.getString("agentSource"))
                                ? List.of()
                                : resourceReferences(node, "datasetIds", context))
                .ragConfig(ragConfiguration(node))
                .maxIterations(node.getInt("maxIterations", 6))
                .maxModelCalls(node.getInt("maxModelCalls", 0))
                .maxToolCalls(node.getInt("maxToolCalls", 0))
                .maxTotalTokens(tokenBudget(node.get("maxTotalTokens")))
                .approvalRequiredTools(new java.util.HashSet<>(stringList(node.get("approvalRequiredTools"))))
                .delegateAgentIds(stringList(node.get("delegateAgentIds")))
                .modelSettings(modelSettings(node))
                .outputSchema(outputSchema(node))
                .memoryEnabled(memoryEnabled(node, context))
                .memoryWindow(node.getInt("memoryWindow", 20))
                .build();
    }

    private static NodeResult waitForApproval(
            NodeDef node, ExecutionContext context, AgentResponse response, long tokens, String expiry) {
        return NodeResult.waiting(new io.aigoodle.workflow.node.WorkflowWaitRequest(
                        NodeType.HUMAN_INPUT,
                        context.getRunId() + ":" + node.getId(),
                        approvalSchema(response),
                        expiry == null ? null : java.time.Instant.parse(expiry),
                        null,
                        java.util.UUID.randomUUID().toString()))
                .output("agentRunId", response.getRunId())
                .output("pendingApprovals", response.getPendingApprovals())
                .usage(tokens, null);
    }

    @Override
    public void cancelWaiting(NodeDef node, java.util.Map<String, Object> saved) {
        if (handoff != null
                && saved.get("_a2aPeer") instanceof String peer
                && saved.get("taskId") instanceof String task)
            handoff.cancel(io.aigoodle.common.context.UserContextHolder.currentTenantId(), peer, task);
        String run = string(saved.get("_agentRunId"));
        if (run != null) agentRuntime.cancel(run);
    }

    private static java.util.Map<String, Object> approvalSchema(AgentResponse response) {
        var properties = new java.util.LinkedHashMap<String, Object>();
        for (var approval : response.getPendingApprovals())
            properties.put(
                    approval.getApprovalId(),
                    java.util.Map.of(
                            "type",
                            "string",
                            "title",
                            "工具审批：" + approval.getToolName(),
                            "description",
                            firstNonBlank(approval.getDisplayInput(), approval.getToolInput(), "{}"),
                            "enum",
                            List.of("APPROVE", "DENY"),
                            "x-component",
                            "select"));
        var schema = new java.util.LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("title", "Agent 工具审批");
        schema.put("description", "请核对每个工具的参数，然后批准或拒绝执行。");
        schema.put("properties", properties);
        schema.put("required", List.copyOf(properties.keySet()));
        schema.put("x-interaction-id", com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr());
        schema.put("x-access-token", java.util.UUID.randomUUID().toString());
        schema.put("x-presentation-mode", "INLINE");
        schema.put("x-agent-run-id", response.getRunId());
        return schema;
    }

    private static io.aigoodle.agent.runtime.AgentResumeCommand resumeCommand(
            Object resume, java.util.Map<String, Object> saved) {
        if (!(resume instanceof java.util.Map<?, ?> values))
            throw new IllegalArgumentException("Approval decisions are required");
        if ((values.containsKey("approvalId") && values.containsKey("decision"))
                || values.get("decisions") instanceof Map<?, ?>)
            return io.aigoodle.common.util.JsonUtils.convert(
                    resume, io.aigoodle.agent.runtime.AgentResumeCommand.class);
        var decisions = new java.util.LinkedHashMap<String, io.aigoodle.agent.runtime.AgentResumeCommand.Decision>();
        if (saved.get("_agentPendingApprovals") instanceof List<?> approvals)
            for (var raw : approvals) {
                var approval = io.aigoodle.common.util.JsonUtils.convert(raw, AgentResponse.PendingApproval.class);
                Object value = values.get(approval.getApprovalId());
                if (value == null) throw new IllegalArgumentException("Missing decision for " + approval.getToolName());
                decisions.put(
                        approval.getApprovalId(),
                        io.aigoodle.agent.runtime.AgentResumeCommand.Decision.valueOf(value.toString()));
            }
        return new io.aigoodle.agent.runtime.AgentResumeCommand(null, null, decisions);
    }

    private static java.util.Map<String, Object> modelSettings(NodeDef node) {
        var settings = new java.util.LinkedHashMap<String, Object>();
        if (node.get("model") instanceof java.util.Map<?, ?> model) {
            mergeModelSettings(settings, model.get("completion_params")); // Legacy workflow drafts.
            mergeModelSettings(settings, model.get("completionParams")); // Current model picker.
        }
        mergeModelSettings(settings, node.get("modelSettings")); // Explicit API overrides.
        return settings;
    }

    private static void mergeModelSettings(java.util.Map<String, Object> target, Object configured) {
        if (!(configured instanceof java.util.Map<?, ?> values)) return;
        // These keys describe the same switch. A newer layer must not leave an older alias in control.
        var thinkingKeys = java.util.List.of("thinkingMode", "enable_thinking", "thinking_mode");
        if (thinkingKeys.stream().anyMatch(key -> values.get(key) != null)) thinkingKeys.forEach(target::remove);
        values.forEach((key, value) -> target.put(String.valueOf(key), value));
    }

    private static long tokenBudget(Object value) {
        long budget = value == null ? 0 : Long.parseLong(value.toString());
        if (budget < 0) throw new IllegalArgumentException("maxTotalTokens must not be negative");
        return budget;
    }

    private static String prompt(Object value, String fallback) {
        if (value instanceof java.util.Map<?, ?> map) return firstNonBlank(string(map.get("text")), fallback);
        return firstNonBlank(string(value), fallback);
    }

    private static AgentRagConfig ragConfiguration(NodeDef node) {
        return node.get("ragConfig") == null
                ? AgentRagConfig.defaults()
                : io.aigoodle.common.util.JsonUtils.mapper().convertValue(node.get("ragConfig"), AgentRagConfig.class);
    }

    private static Map<String, io.aigoodle.tool.ToolResultPresentation> toolResultPresentations(NodeDef node) {
        var result = new java.util.LinkedHashMap<String, io.aigoodle.tool.ToolResultPresentation>();
        if (node.get("tools") instanceof List<?> tools)
            for (Object item : tools) {
                if (!(item instanceof Map<?, ?> tool) || Boolean.FALSE.equals(tool.get("enabled"))) continue;
                String name = firstNonBlank(string(tool.get("name")), string(tool.get("toolName")));
                Object configured = tool.get("resultPresentation");
                if (configured == null) continue;
                if (!(configured instanceof Map<?, ?> value))
                    throw new IllegalArgumentException("Tool resultPresentation must be an object: " + name);
                if (name != null)
                    result.put(
                            name,
                            new io.aigoodle.tool.ToolResultPresentation(
                                    string(value.get("format")), string(value.get("instructions"))));
            }
        return result;
    }

    private static Map<String, Map<String, Object>> toolParameterPresets(NodeDef node, ExecutionContext context) {
        if (!(node.get("tools") instanceof List<?> tools)) return Map.of();
        var result = new java.util.LinkedHashMap<String, Map<String, Object>>();
        for (Object item : tools) {
            if (!(item instanceof Map<?, ?> tool) || Boolean.FALSE.equals(tool.get("enabled"))) continue;
            String name = firstNonBlank(string(tool.get("name")), string(tool.get("toolName")));
            Object configured = tool.get("presetParameters");
            if (configured == null) continue;
            if (!(configured instanceof Map<?, ?> values)) {
                throw new IllegalArgumentException("Tool presetParameters must be an object: " + name);
            }
            if (name != null && !values.isEmpty()) {
                var resolved = new java.util.LinkedHashMap<String, Object>();
                values.forEach((key, value) -> resolved.put(String.valueOf(key), resolveToolParameter(value, context)));
                result.put(name, resolved);
            }
        }
        return result;
    }

    private static Object resolveToolParameter(Object value, ExecutionContext context) {
        if (value instanceof String template) {
            var matcher = java.util.regex.Pattern.compile("\\{\\{#\\s*([a-zA-Z0-9_\\-.\\[\\]]+)\\s*#}}")
                    .matcher(template.trim());
            if (matcher.matches()) {
                Object resolved = context.getPool().get(matcher.group(1));
                if (resolved == null)
                    throw new IllegalArgumentException("Tool preset variable is missing: " + matcher.group(1));
                return resolved;
            }
            return VariableResolver.render(template, context.getPool());
        }
        if (value instanceof Map<?, ?> map) {
            var resolved = new java.util.LinkedHashMap<String, Object>();
            map.forEach((key, item) -> resolved.put(String.valueOf(key), resolveToolParameter(item, context)));
            return resolved;
        }
        if (value instanceof List<?> list)
            return list.stream()
                    .map(item -> resolveToolParameter(item, context))
                    .toList();
        return value;
    }

    private static List<String> toolNames(NodeDef node) {
        Object tools = node.get("tools");
        if (!(tools instanceof List<?> list)) return List.of();
        return list.stream()
                .filter(item -> !(item instanceof java.util.Map<?, ?> map) || !Boolean.FALSE.equals(map.get("enabled")))
                .map(item -> item instanceof java.util.Map<?, ?> map
                        ? firstNonBlank(string(map.get("name")), string(map.get("toolName")))
                        : string(item))
                .filter(value -> value != null && !value.isBlank())
                .toList();
    }

    /** Fixed catalog selections and caller-supplied references share the same runtime scope. */
    private static List<String> resourceReferences(NodeDef node, String field, ExecutionContext context) {
        var references = new java.util.LinkedHashSet<String>();
        addResourceReferences(references, node.get(field), field);
        Object binding = node.get(field + "Variable");
        if (binding != null && !"".equals(binding)) {
            if (!(binding instanceof String template))
                throw new IllegalArgumentException(field + "Variable must be a variable reference");
            var matcher = java.util.regex.Pattern.compile("\\{\\{#\\s*([a-zA-Z0-9_\\-.\\[\\]]+)\\s*#}}")
                    .matcher(template.trim());
            if (!matcher.matches()) throw new IllegalArgumentException(field + "Variable must be a variable reference");
            Object value = context.getPool().get(matcher.group(1));
            if (value == null) throw new IllegalArgumentException("Resource variable is missing: " + matcher.group(1));
            addResourceReferences(references, value, field);
        }
        return List.copyOf(references);
    }

    private static void addResourceReferences(java.util.Set<String> target, Object value, String field) {
        if (value == null) return;
        if (value instanceof String reference) {
            if (!reference.isBlank()) target.add(reference.trim());
        } else if (value instanceof List<?> references) {
            for (Object reference : references) {
                if (!(reference instanceof String))
                    throw new IllegalArgumentException(field + " must contain only ID/code strings");
                addResourceReferences(target, reference, field);
            }
        } else {
            throw new IllegalArgumentException(field + " must be an ID/code string or an array of strings");
        }
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        return list.stream()
                .map(AgentNodeExecutor::string)
                .filter(item -> item != null && !item.isBlank())
                .toList();
    }

    private static boolean booleanValue(Object value, boolean fallback) {
        return value == null
                ? fallback
                : value instanceof Boolean bool ? bool : Boolean.parseBoolean(String.valueOf(value));
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (value != null && !value.isBlank()) return value;
        return null;
    }
}
