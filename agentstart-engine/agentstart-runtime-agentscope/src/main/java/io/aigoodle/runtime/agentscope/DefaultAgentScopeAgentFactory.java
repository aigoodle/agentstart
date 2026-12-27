package io.aigoodle.runtime.agentscope;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.ConflictPolicy;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.runtime.ModelInstance;
import io.aigoodle.model.runtime.ModelInstanceResolver;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.tool.execution.CurrentUserToolExecutionContextProvider;
import io.aigoodle.tool.execution.ToolExecutionContext;
import io.aigoodle.tool.execution.ToolExecutionContextProvider;
import java.util.LinkedHashSet;
import java.util.Objects;

/** Builds a call-owned SDK agent from the platform's tenant-scoped model and tool catalog. */
public final class DefaultAgentScopeAgentFactory implements AgentScopeAgentFactory {
    private final io.aigoodle.memory.MemoryManager memory;
    private final ModelInstanceResolver models;
    private final ToolRegistry tools;
    private final ToolExecutionContextProvider identities;
    private final SkillResolver skills;
    private final AgentStateStore stateStore;
    private final java.util.function.Function<AgentDefinition, java.util.List<io.aigoodle.tool.ToolDefinition>> catalog;

    public DefaultAgentScopeAgentFactory(ModelInstanceResolver models, ToolRegistry tools, SkillResolver skills) {
        this(models, tools, skills, new InMemoryAgentStateStore());
    }

    public DefaultAgentScopeAgentFactory(
            ModelInstanceResolver models, ToolRegistry tools, SkillResolver skills, AgentStateStore stateStore) {
        this(models, tools, skills, stateStore, null);
    }

    public DefaultAgentScopeAgentFactory(
            ModelInstanceResolver models,
            ToolRegistry tools,
            SkillResolver skills,
            AgentStateStore stateStore,
            java.util.function.Function<AgentDefinition, java.util.List<io.aigoodle.tool.ToolDefinition>> catalog) {
        this(models, tools, skills, stateStore, catalog, null);
    }

    public DefaultAgentScopeAgentFactory(
            ModelInstanceResolver models,
            ToolRegistry tools,
            SkillResolver skills,
            AgentStateStore stateStore,
            java.util.function.Function<AgentDefinition, java.util.List<io.aigoodle.tool.ToolDefinition>> catalog,
            io.aigoodle.memory.MemoryManager memory) {
        this(models, tools, skills, stateStore, catalog, memory, new CurrentUserToolExecutionContextProvider());
    }

    /** 受管运行时与直接调用工具使用同一个可信身份提供者。 */
    public DefaultAgentScopeAgentFactory(
            ModelInstanceResolver models,
            ToolRegistry tools,
            SkillResolver skills,
            AgentStateStore stateStore,
            java.util.function.Function<AgentDefinition, java.util.List<io.aigoodle.tool.ToolDefinition>> catalog,
            io.aigoodle.memory.MemoryManager memory,
            ToolExecutionContextProvider identities) {
        this.identities = Objects.requireNonNull(identities, "identities");
        this.memory = memory;
        this.models = Objects.requireNonNull(models, "models");
        this.tools = Objects.requireNonNull(tools, "tools");
        this.skills = Objects.requireNonNull(skills, "skills");
        this.catalog = catalog;
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore");
        if (!stateStore.supportsVersioning()) {
            throw new IllegalArgumentException(
                    "AgentScope state store must support versioned writes for shared sessions");
        }
    }

    private AgentScopeModels nativeModels = new AgentScopeModels();
    private io.aigoodle.observability.api.LlmMeasurementSink metrics;
    private io.aigoodle.telemetry.api.ObservationTracer tracer = io.aigoodle.telemetry.api.ObservationTracer.NOOP;
    private java.nio.file.Path workspace;
    private boolean sdkMemory;
    private int compactTokens = 24000;

    void configure(
            AgentScopeModels nativeModels,
            io.aigoodle.observability.api.LlmMeasurementSink metrics,
            io.aigoodle.telemetry.api.ObservationTracer tracer,
            java.nio.file.Path workspace,
            boolean sdkMemory,
            int compactTokens) {
        if (nativeModels != null) this.nativeModels = nativeModels;
        this.metrics = metrics;
        if (tracer != null) this.tracer = tracer;
        this.workspace = workspace;
        this.sdkMemory = sdkMemory;
        this.compactTokens = compactTokens;
    }

    @Override
    public ReActAgent create(AgentDefinition definition, AgentRequest request, RuntimeContext context) {
        return build(definition, request, context, false).core();
    }

    @Override
    public AgentScopeExecution open(AgentDefinition definition, AgentRequest request, RuntimeContext context) {
        var execution = build(definition, request, context, workspace != null);
        try {
            if (!request.hasChatHistory()) seedLegacyHistory(execution, definition, context);
            return execution;
        } catch (RuntimeException failure) {
            execution.close();
            throw failure;
        }
    }

    private AgentScopeExecution build(
            AgentDefinition definition, AgentRequest request, RuntimeContext context, boolean harness) {
        if ((!definition.getDelegateAgentIds().isEmpty()
                        || !definition.getDatasetIds().isEmpty())
                && catalog == null) {
            throw new PlatformException(
                    "agentscope_delegation_unavailable", "AgentScope delegation is not configured", null);
        }
        String tenant = context.get("tenantId");
        var principal = UserContextHolder.get();
        var identity = identities.currentContext();
        if (!tenant.equals(identity.tenantId())) throw new SecurityException("AgentScope caller tenant mismatch");
        var execution = new ToolExecutionContext(
                context.get("runId"), tenant, identity.ownerId(), context.get("conversationId"), identity.metadata());
        var skill = skills.resolve(tenant, definition.getSkillIds());
        String prompt = definition.getInstructions() == null ? "" : definition.getInstructions();
        if (skill.prompt() != null && !skill.prompt().isBlank()) prompt += "\n\n" + skill.prompt();
        String retrieval = io.aigoodle.agent.knowledge.AgentKnowledgePrompt.instructions(definition);
        if (!retrieval.isBlank()) prompt += "\n\n" + retrieval;
        if (memory != null && definition.isMemoryEnabled() && !(harness && sdkMemory)) {
            String conversationId = context.get("conversationId");
            int remaining = 6000;
            for (var item : memory.personalContext(
                    tenant,
                    io.aigoodle.memory.MemoryIdentity.owner(conversationId),
                    conversationId,
                    request.getQuery(),
                    Math.max(1, definition.getMemoryWindow() / 3))) {
                String fact = "\n[Personal memory; recorded " + item.createdAt() + "; updated " + item.updatedAt()
                        + "] " + item.content();
                if (fact.length() > remaining) continue;
                prompt += fact;
                remaining -= fact.length();
            }
        }
        var names = new LinkedHashSet<>(definition.getToolNames());
        names.addAll(skill.toolNames());
        if (names.isEmpty() && !definition.isToolSelectionConfigured()) names.addAll(tools.names());
        ToolRegistry executionTools = tools;
        if (!definition.getDelegateAgentIds().isEmpty()
                || !definition.getDatasetIds().isEmpty()) {
            if (definition.getId() != null && definition.getDelegateAgentIds().contains(definition.getId())) {
                throw new IllegalArgumentException("An agent cannot delegate to itself");
            }
            var resolved = catalog.apply(definition.toBuilder()
                    .tenantId(tenant)
                    .toolNames(java.util.List.copyOf(names))
                    .build());
            java.util.List<io.aigoodle.agent.api.AgentStep> previousSteps = context.get("previousSteps");
            if (previousSteps != null)
                for (var tool : resolved) {
                    if (tool instanceof io.aigoodle.agent.knowledge.AgentKnowledgeSearchTool knowledge)
                        knowledge.restoreBudget(previousSteps);
                }
            executionTools = tools.scoped(resolved);
            names = new LinkedHashSet<>(executionTools.names());
        }
        executionTools = executionTools
                .withArgumentPresets(definition.getToolParameterPresets())
                .withResultPresentations(definition.getToolResultPresentations());
        Toolkit toolkit = new Toolkit();
        Integer usedModels = context.get("usedModelCalls");
        Integer usedTools = context.get("usedToolCalls");
        var budget = new AgentScopeCallBudget(
                definition.getMaxModelCalls(),
                definition.getMaxToolCalls(),
                usedModels == null ? 0 : usedModels,
                usedTools == null ? 0 : usedTools);
        io.aigoodle.agent.api.AgentUsage previousUsage = context.get("previousUsage");
        budget.tokenBudget(definition.getMaxTotalTokens(), previousUsage == null ? 0 : previousUsage.totalTokens());
        context.put("callBudget", budget);
        for (String name : names)
            toolkit.registerAgentTool(
                    new GovernedAgentScopeTool(executionTools, name, principal, execution, budget::toolCall));
        var permissions = io.agentscope.core.permission.PermissionContextState.builder()
                .mode(io.agentscope.core.permission.PermissionMode.DEFAULT);
        for (String name : names) {
            var behavior = definition.getApprovalRequiredTools().contains(name)
                    ? io.agentscope.core.permission.PermissionBehavior.ASK
                    : io.agentscope.core.permission.PermissionBehavior.ALLOW;
            var rule = new io.agentscope.core.permission.PermissionRule(name, null, behavior, "agentstart");
            if (behavior == io.agentscope.core.permission.PermissionBehavior.ASK) permissions.addAskRule(name, rule);
            else permissions.addAllowRule(name, rule);
        }
        boolean useSdkMemory = harness && sdkMemory && definition.isMemoryEnabled();
        var retiredInternalCalls = new java.util.HashSet<String>();
        if (harness && !names.contains("wait_async_results")) retiredInternalCalls.add("wait_async_results");
        if (useSdkMemory) {
            prompt += "\nLong-term memory is for durable user facts and preferences. Do not save tool availability, "
                    + "task progress, transient failures or generation outcomes. Finish the user's requested task "
                    + "before optional memory maintenance. Current tool results are authoritative; historical "
                    + "tool availability notes do not establish the current status of a tool.";
            for (String name : java.util.List.of("memory_save", "memory_search", "memory_get")) {
                if (names.contains(name)) continue; // Platform tools retain their own policy.
                var behavior = definition.getApprovalRequiredTools().contains(name)
                        ? io.agentscope.core.permission.PermissionBehavior.ASK
                        : io.agentscope.core.permission.PermissionBehavior.ALLOW;
                var rule = new io.agentscope.core.permission.PermissionRule(name, null, behavior, "agentstart-memory");
                if (behavior == io.agentscope.core.permission.PermissionBehavior.ASK)
                    permissions.addAskRule(name, rule);
                else {
                    permissions.addAllowRule(name, rule);
                    // Skip legacy pending maintenance once, rather than silently approving an old write.
                    if (name.equals("memory_save")) retiredInternalCalls.add(name);
                }
            }
        }
        String resourceTenant = definition.getResourceTenantId();
        if (resourceTenant == null || resourceTenant.isBlank()) resourceTenant = tenant;
        final String modelTenant = resourceTenant;
        ModelInstance instance = principal != null && !tenant.equals(modelTenant)
                ? UserContextHolder.callAs(
                        principal.toBuilder().tenantId(modelTenant).build(),
                        () -> resolveModel(modelTenant, definition))
                : resolveModel(modelTenant, definition);
        var parentScope = io.aigoodle.common.context.ModelExecutionScope.current();
        var modelScope = new io.aigoodle.common.context.ModelExecutionScope.Attribution(
                tenant,
                parentScope != null && tenant.equals(parentScope.tenantId()) && parentScope.appId() != null
                        ? parentScope.appId()
                        : definition.getId(),
                context.get("conversationId"),
                context.get("runId"),
                parentScope == null ? null : parentScope.nodeId());
        var source = nativeModels.create(instance, definition.getModelSettings());
        java.util.function.Consumer<io.aigoodle.agent.api.AgentUsage> usageRecorder = context.get("usageRecorder");
        final var maintenanceModel = new TrackedAgentScopeModel(
                source, instance.getEndpoint(), definition.getModelSettings(),
                budget, usageRecorder, metrics, tracer, modelScope);
        io.agentscope.core.model.Model model = maintenanceModel;
        var turn = request.getChatArtifactTurn();
        if (turn != null) {
            var material = io.aigoodle.agent.context.ArtifactPrompt.userMessage(turn, definition.isMemoryEnabled());
            prompt = turn.appendInstructions(prompt);
            if (material != null)
                model = new TrackedAgentScopeModel(
                        source, instance.getEndpoint(), definition.getModelSettings(),
                        budget, usageRecorder, metrics, tracer, modelScope,
                        io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter.toSdk(material));
        }
        if (definition.getStrategy() == io.aigoodle.agent.api.AgentStrategyType.PLAN_EXECUTE) {
            model = new PlanningAgentScopeModel(model, context, Math.max(1, definition.getMaxIterations()));
            prompt +=
                    "\nFollow the execution plan. Execute its steps using the available tools, then synthesize the final answer from their actual results.";
        }
        boolean durable = (definition.isMemoryEnabled() && !request.hasChatHistory())
                || !definition.getApprovalRequiredTools().isEmpty();
        var sessionStore = durable ? stateStore : new InMemoryAgentStateStore();
        if (harness) {
            final var platformNames = java.util.Set.copyOf(names);
            var internalBudget = new io.agentscope.core.middleware.MiddlewareBase() {
                public java.util.Set<ExtensionPoint> activePoints() {
                    return java.util.Set.of(ExtensionPoint.ON_ACTING);
                }

                public reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent> onActing(
                        io.agentscope.core.agent.Agent agent,
                        RuntimeContext ctx,
                        io.agentscope.core.middleware.ActingInput input,
                        java.util.function.Function<
                                        io.agentscope.core.middleware.ActingInput,
                                        reactor.core.publisher.Flux<io.agentscope.core.event.AgentEvent>>
                                next) {
                    return reactor.core.publisher.Flux.defer(() -> {
                        for (var call : input.toolCalls())
                            if (!platformNames.contains(call.getName())) budget.toolCall();
                        return next.apply(input);
                    });
                }
            };
            var builder = io.agentscope.harness.agent.HarnessAgent.builder()
                    .name(definition.getName() == null ? "agent" : definition.getName())
                    .sysPrompt(prompt)
                    .model(model)
                    .toolkit(toolkit)
                    .maxIters(definition.getMaxIterations())
                    .permissionContext(permissions.build())
                    .stateStore(sessionStore)
                    .journalEnabled(false)
                    .conflictPolicy(ConflictPolicy.FAIL)
                    .middleware(internalBudget)
                    .workspace(workspace.resolve(digest(context.getUserId())).resolve(digest(definition.getId())))
                    .disableFilesystemTools()
                    .disableShellTool()
                    .disableWebTools()
                    .disableDynamicSkills()
                    .disableDefaultWorkspaceSkills()
                    .disableSubagents()
                    // Platform connector tools own polling/artifact transfers; SDK inbox task IDs are unrelated.
                    .executionHostHandlesAsyncWork()
                    .disableToolsConfig()
                    .disableAtPathExpansion();
            builder.compaction(io.agentscope.harness.agent.memory.compaction.CompactionConfig.builder()
                    .triggerTokens(compactTokens)
                    .keepMessages(Math.max(4, definition.getMemoryWindow()))
                    .model(maintenanceModel)
                    .build());
            context.put("sdkMemory", useSdkMemory);
            if (!definition.isMemoryEnabled()) builder.disableWorkspaceContext();
            if (useSdkMemory) {
                builder.memory(io.agentscope.harness.agent.memory.MemoryConfig.builder()
                        .model(maintenanceModel)
                        .flushTrigger(io.agentscope.harness.agent.memory.MemoryConfig.FlushTrigger.always())
                        .build());
                // Agents are call-owned; SDK-local timers would reset every turn. CAS the maintenance
                // window in the shared state store so repeated calls/replicas do not duplicate paid work.
                if (!claimMemoryMaintenance(tenant, definition.getId(), context.getUserId()))
                    builder.disableMemoryHooks();
            }
            return new AgentScopeExecution(builder.build(), retiredInternalCalls);
        }
        return new AgentScopeExecution(ReActAgent.builder()
                .journalEnabled(false)
                .permissionContext(permissions.build())
                .conflictPolicy(ConflictPolicy.FAIL)
                .stateStore(sessionStore)
                .name(definition.getName() == null ? "agent" : definition.getName())
                .sysPrompt(prompt)
                .maxIters(definition.getMaxIterations())
                .toolkit(toolkit)
                .model(model)
                .build());
    }

    private void seedLegacyHistory(AgentScopeExecution execution, AgentDefinition definition, RuntimeContext context) {
        if (memory == null || !definition.isMemoryEnabled() || context.get("previousUsage") != null) return;
        var delegate = execution.delegate();
        if (!delegate.getAgentState(context).getContext().isEmpty()) return;
        String conversation = context.get("conversationId");
        java.util.List<io.aigoodle.memory.MemoryItem> history = memory.history(
                context.get("tenantId"),
                io.aigoodle.memory.MemoryIdentity.owner(conversation),
                conversation,
                Math.max(1, Math.min(500, definition.getMemoryWindow())));
        if (history == null || history.isEmpty()) return;
        var messages = new java.util.ArrayList<io.agentscope.core.message.Msg>();
        int characters = 0;
        for (int index = history.size() - 1; index >= 0; index--) {
            var item = history.get(index);
            if (item.content() == null || item.content().isBlank()) continue;
            if (characters + item.content().length() > 16000) break;
            io.agentscope.core.message.MsgRole role;
            try {
                role = io.agentscope.core.message.MsgRole.valueOf(item.role().name());
            } catch (IllegalArgumentException nonConversation) {
                continue;
            }
            messages.add(
                    0,
                    io.agentscope.core.message.Msg.builder()
                            .role(role)
                            .textContent(item.content())
                            .build());
            characters += item.content().length();
        }
        if (!messages.isEmpty())
            delegate.updateAgentState(context, "legacy_history_migrated", state -> {
                if (state.getContext().isEmpty()) state.contextMutable().addAll(messages);
            });
    }

    private record MaintenanceWindow(long nextAtMillis) implements io.agentscope.core.state.State {}

    private boolean claimMemoryMaintenance(String tenant, String agentId, String userId) {
        String session = AgentScopeRuntime.key(tenant, agentId, "__memory_maintenance__");
        var existing = stateStore.getVersioned(userId, session, "maintenance", MaintenanceWindow.class);
        long now = System.currentTimeMillis();
        if (existing.value() != null && existing.value().nextAtMillis() > now) return false;
        return stateStore.saveIfVersion(
                        userId, session, "maintenance", new MaintenanceWindow(now + 600_000), existing.version())
                != io.agentscope.core.state.AgentStateStore.UNVERSIONED;
    }

    static String digest(String value) {
        try {
            return java.util.HexFormat.of()
                    .formatHex(java.security.MessageDigest.getInstance("SHA-256")
                            .digest(String.valueOf(value).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    void forgetPersonalState(String tenant, String owner, String conversationId) {
        String userKey = AgentScopeRuntime.key(tenant, owner);
        // SDK consolidated facts do not retain per-conversation deletion provenance. Clear all derived
        // native memories for this identity so forgetting a conversation cannot leave its facts behind.
        if (workspace != null) {
            var personalRoot = workspace.resolve(digest(userKey));
            if (java.nio.file.Files.exists(personalRoot))
                try (var paths = java.nio.file.Files.walk(personalRoot)) {
                    for (var path :
                            paths.sorted(java.util.Comparator.reverseOrder()).toList())
                        java.nio.file.Files.deleteIfExists(path);
                } catch (java.io.IOException failure) {
                    throw new IllegalStateException("Could not forget AgentScope workspace", failure);
                }
        }
        for (String session : stateStore.listSessionIds(userKey)) {
            if (conversationId == null) {
                stateStore.delete(userKey, session);
                continue;
            }
            var parts = io.aigoodle.common.util.JsonUtils.parse(
                    new String(
                            java.util.Base64.getUrlDecoder().decode(session), java.nio.charset.StandardCharsets.UTF_8),
                    new com.fasterxml.jackson.core.type.TypeReference<java.util.List<String>>() {});
            if ((parts.size() == 3 || parts.size() == 4)
                    && tenant.equals(parts.get(0)) && conversationId.equals(parts.get(2)))
                stateStore.delete(userKey, session);
        }
    }

    private ModelInstance resolveModel(String tenant, AgentDefinition definition) {
        if (definition.getModelName() == null || definition.getModelName().isBlank()) {
            return models.getDefaultInstance(tenant, ModelType.LLM);
        }
        return models.getChatInstance(tenant, definition.getModelProvider(), definition.getModelName());
    }
}
