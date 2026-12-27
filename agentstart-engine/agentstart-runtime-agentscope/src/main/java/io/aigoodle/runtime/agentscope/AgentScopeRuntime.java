package io.aigoodle.runtime.agentscope;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.*;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.agent.runtime.AgentRunEvent;
import io.aigoodle.agent.runtime.AgentRunSnapshot;
import io.aigoodle.agent.runtime.AgentRunStatus;
import io.aigoodle.agent.runtime.AgentRunStore;
import io.aigoodle.agent.runtime.AgentRuntimeCapabilities;
import io.aigoodle.agent.runtime.AgentRuntimeExtension;
import io.aigoodle.agent.runtime.InMemoryAgentRunStore;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** A factory-owned AgentScope execution boundary; core Agent APIs never expose SDK types. */
public final class AgentScopeRuntime implements AgentRuntimeExtension {
    private final Map<String, AgentScopeAgentFactory> factories;
    private final Supplier<AgentRunStore> store;
    private final io.aigoodle.memory.MemoryManager memory;
    private io.aigoodle.telemetry.api.ObservationTracer tracer = io.aigoodle.telemetry.api.ObservationTracer.NOOP;

    public void setObservationTracer(io.aigoodle.telemetry.api.ObservationTracer tracer) {
        this.tracer = tracer == null ? io.aigoodle.telemetry.api.ObservationTracer.NOOP : tracer;
    }

    private record RunKey(String tenant, String runId) {}

    private static final class ActiveRun {
        final Thread thread = Thread.currentThread();
        volatile boolean cancelled;
    }

    private final java.util.concurrent.ConcurrentMap<RunKey, ActiveRun> activeRuns =
            new java.util.concurrent.ConcurrentHashMap<>();

    public AgentScopeRuntime(Map<String, AgentScopeAgentFactory> factories) {
        this(factories, new InMemoryAgentRunStore());
    }

    public AgentScopeRuntime(Map<String, AgentScopeAgentFactory> factories, AgentRunStore store) {
        this(factories, () -> store);
    }

    AgentScopeRuntime(Map<String, AgentScopeAgentFactory> factories, Supplier<AgentRunStore> store) {
        this(factories, store, null);
    }

    AgentScopeRuntime(
            Map<String, AgentScopeAgentFactory> factories,
            Supplier<AgentRunStore> store,
            io.aigoodle.memory.MemoryManager memory) {
        this.memory = memory;
        this.factories = Map.copyOf(factories);
        this.store = Objects.requireNonNull(store, "store");
    }

    @Override
    public Optional<AgentRunSnapshot> findRun(String runId) {
        return store.get().find(UserContextHolder.currentTenantId(), runId);
    }

    @Override
    public List<AgentRunEvent> runEvents(String runId, long afterSequence, int limit) {
        return store.get().events(UserContextHolder.currentTenantId(), runId, afterSequence, limit);
    }

    @Override
    public AgentRunSnapshot cancel(String runId) {
        String tenant = UserContextHolder.currentTenantId();
        AgentRunStore runStore = store.get();
        var key = new RunKey(tenant, runId);
        var active = activeRuns.get(key);
        if (active != null) {
            synchronized (active) {
                var snapshot = requireRun(runStore, tenant, runId);
                if (snapshot.status().isTerminal()) return snapshot;
                var cancelled =
                        runStore.transition(tenant, runId, AgentRunStatus.CANCELLED, null, "Cancelled by caller");
                active.cancelled = true;
                active.thread.interrupt();
                return cancelled;
            }
        }
        var snapshot = requireRun(runStore, tenant, runId);
        return snapshot.status().isTerminal()
                ? snapshot
                : runStore.transition(tenant, runId, AgentRunStatus.CANCELLED, null, "Cancelled by caller");
    }

    private static AgentRunSnapshot requireRun(AgentRunStore runStore, String tenant, String runId) {
        var snapshot = runStore.find(tenant, runId)
                .orElseThrow(() -> new PlatformException("agent_run_not_found", "Agent run not found", null));
        var definition = JsonUtils.parse(snapshot.definitionJson(), AgentDefinition.class);
        if (!"AGENTSCOPE".equalsIgnoreCase(definition.getRuntimeType())) {
            throw new PlatformException("agent_runtime_mismatch", "Run belongs to another runtime", null);
        }
        return snapshot;
    }

    @Override
    public AgentRuntimeCapabilities capabilities() {
        return new AgentRuntimeCapabilities(
                List.of(io.aigoodle.agent.api.AgentStrategyType.values()), true, true, true, true);
    }

    @Override
    public String runtimeType() {
        return "AGENTSCOPE";
    }

    @Override
    public AgentResponse run(
            AgentDefinition definition, AgentRequest request, Consumer<AgentStep> steps, Consumer<String> tokens) {
        var overrides = request.getChatOverrides();
        if (overrides != null && overrides.hasSettings())
            definition = definition.toBuilder()
                    .modelSettings(overrides.settings(definition.getModelSettings()))
                    .build();
        return execute(definition, request.forOutputContract(definition), steps, tokens, null, null);
    }

    private record ApprovalOwner(
            String userId,
            int modelCalls,
            int toolCalls,
            String resourceTenantId,
            io.aigoodle.telemetry.api.TraceContext traceContext) {}

    @Override
    public AgentResponse resume(String runId, io.aigoodle.agent.runtime.AgentResumeCommand command) {
        String tenant = UserContextHolder.currentTenantId();
        var snapshot = requireRun(store.get(), tenant, runId);
        if (snapshot.status() != AgentRunStatus.WAITING_APPROVAL) {
            throw new PlatformException("agent_run_not_paused", "Run is not waiting for approval", null);
        }
        var paused = JsonUtils.parse(snapshot.responseJson(), AgentResponse.class);
        if (paused.getCheckpoint() == null
                || !"AGENTSCOPE".equals(paused.getCheckpoint().strategy())) {
            throw new PlatformException("agent_checkpoint_invalid", "SDK approval checkpoint is missing", null);
        }
        var owner = JsonUtils.parse(paused.getCheckpoint().stateJson(), ApprovalOwner.class);
        if (!Objects.equals(owner.userId(), UserContextHolder.currentUserId())) {
            throw new SecurityException("Only the original caller can resume this run");
        }
        var message = AgentScopeApprovalBridge.confirmation(paused.getPendingApprovals(), command);
        try (var traceScope = io.aigoodle.telemetry.api.ObservationContext.open(
                owner.traceContext() == null
                        ? io.aigoodle.telemetry.api.ObservationContext.current()
                        : owner.traceContext())) {
            return execute(
                    JsonUtils.parse(snapshot.definitionJson(), AgentDefinition.class).toBuilder()
                            .resourceTenantId(owner.resourceTenantId())
                            .build(),
                    JsonUtils.parse(snapshot.requestJson(), AgentRequest.class),
                    null,
                    null,
                    snapshot,
                    message);
        }
    }

    private AgentResponse execute(
            AgentDefinition definition,
            AgentRequest request,
            Consumer<AgentStep> steps,
            Consumer<String> tokens,
            AgentRunSnapshot resumed,
            io.agentscope.core.message.Msg confirmation) {
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(request, "request");
        String tenant =
                definition.getTenantId() == null || definition.getTenantId().isBlank()
                        ? UserContextHolder.currentTenantId()
                        : definition.getTenantId();
        if (UserContextHolder.isAuthenticated() && !tenant.equals(UserContextHolder.currentTenantId())) {
            throw new SecurityException("Requested tenant does not match the authenticated tenant");
        }
        String reference = definition.getRuntimeRef();
        reference = reference == null || reference.isBlank() ? "default" : reference.trim();
        AgentScopeAgentFactory factory = factories.get(reference);
        if (factory == null && "default".equals(reference)) {
            factory = factories.get("agentScopeAgentFactory");
            if (factory == null && factories.size() == 1) {
                factory = factories.values().iterator().next();
            }
        }
        if (factory == null) {
            throw new PlatformException(
                    "agent_runtime_unavailable",
                    "AgentScope factory '" + reference + "' is not installed; available factories: "
                            + factories.keySet(),
                    null);
        }
        String conversation = resumed != null
                ? resumed.conversationId()
                : request.getConversationId() == null
                                || request.getConversationId().isBlank()
                        ? com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr()
                        : request.getConversationId();
        AgentResponse response = AgentResponse.forConversation(conversation);
        response.setRunId(
                resumed == null ? com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr() : resumed.runId());
        if (resumed != null) {
            var previous = JsonUtils.parse(resumed.responseJson(), AgentResponse.class);
            response.getSteps().addAll(previous.getSteps());
            response.setIterations(previous.getIterations());
            response.setUsage(previous.getUsage());
        }
        // Keep explicit histories separate from shared SDK sessions. Pending approvals
        // still resolve to the same run and can be forgotten with their conversation.
        String session = request.hasChatHistory()
                ? key(tenant, definition.getId(), conversation, response.getRunId())
                : key(tenant, definition.getId(), definition.isMemoryEnabled() ? conversation : response.getRunId());
        RuntimeContext context = RuntimeContext.builder()
                .userId(key(tenant, io.aigoodle.memory.MemoryIdentity.owner(conversation)))
                .sessionId(session)
                .put("tenantId", tenant)
                .put("conversationId", conversation)
                .put("runId", response.getRunId())
                .build();
        if (resumed != null) {
            var previous = JsonUtils.parse(resumed.responseJson(), AgentResponse.class);
            var counts = JsonUtils.parse(previous.getCheckpoint().stateJson(), ApprovalOwner.class);
            context.put("previousUsage", previous.getUsage());
            context.put("previousSteps", previous.getSteps());
            context.put("usedModelCalls", counts.modelCalls());
            context.put("usedToolCalls", counts.toolCalls());
        }
        if (definition.getOutputSchema() != null)
            context.put("outputSchema", JsonUtils.mapper().valueToTree(definition.getOutputSchema()));
        AgentRunStore runStore = store.get();
        String runId = response.getRunId();
        if (resumed == null)
            runStore.create(
                    runId,
                    definition.toBuilder()
                            .tenantId(tenant)
                            .runtimeType("AGENTSCOPE")
                            .build(),
                    request,
                    conversation);
        Consumer<AgentStep> durableSteps = step -> {
            runStore.appendEvent(tenant, runId, "AGENT_STEP", JsonUtils.toJson(step));
            if (steps != null) steps.accept(step);
        };
        context.put("stepRecorder", (Consumer<AgentStep>) step -> {
            response.addStep(step);
            durableSteps.accept(step);
        });
        context.put("usageRecorder", (java.util.function.Consumer<io.aigoodle.agent.api.AgentUsage>) value -> {
            response.addUsage(value);
            runStore.appendEvent(tenant, runId, "MODEL_USAGE", JsonUtils.toJson(value));
        });
        AgentRunStatus terminal = AgentRunStatus.COMPLETED;
        var activeKey = new RunKey(tenant, runId);
        var active = new ActiveRun();
        if (activeRuns.putIfAbsent(activeKey, active) != null) {
            throw new PlatformException("agent_run_active", "Run is already executing", null);
        }
        try {
            synchronized (active) {
                if (runStore.find(tenant, runId).orElseThrow().status() == AgentRunStatus.CANCELLED) {
                    activeRuns.remove(activeKey, active);
                    response.setStatus(AgentResponse.Status.FAILED);
                    response.setError("Cancelled by caller");
                    return response;
                }
                runStore.transition(tenant, runId, AgentRunStatus.RUNNING, null, null);
                if (resumed == null && request.getOnRunStarted() != null) {
                    try {
                        request.getOnRunStarted().accept(runId);
                    } catch (RuntimeException failure) {
                        runStore.transition(tenant, runId, AgentRunStatus.FAILED, null, "Workflow binding failed");
                        throw failure;
                    }
                }
            }
        } catch (RuntimeException failure) {
            activeRuns.remove(activeKey, active);
            throw failure;
        }
        var trace = new ToolEventTrace();
        var parentAttribution = io.aigoodle.common.context.ModelExecutionScope.current();
        var metadata = new java.util.LinkedHashMap<String, Object>();
        metadata.put("tenant_id", tenant);
        metadata.put("agent_run_id", runId);
        metadata.put("conversation_id", conversation);
        metadata.put("runtime", "AGENTSCOPE");
        if (parentAttribution != null) {
            if (parentAttribution.runId() != null) metadata.put("workflow_execution_id", parentAttribution.runId());
            if (parentAttribution.nodeId() != null) metadata.put("node_id", parentAttribution.nodeId());
        }
        var runObservation = tracer.start(
                "agent." + definition.getName(),
                io.aigoodle.telemetry.api.RunType.chain,
                java.util.Collections.singletonMap("query", request.getQuery()),
                metadata);
        String projectedAnswer = null;
        try (var runScope = io.aigoodle.telemetry.api.ObservationContext.open(runObservation.context());
                var agent = factory.open(definition, request, context)) {
            if (runObservation.context() != null)
                runStore.appendEvent(tenant, runId, "TRACE_CONTEXT", JsonUtils.toJson(runObservation.context()));
            var events = reactor.core.publisher.Flux.defer(() -> active.cancelled
                            ? reactor.core.publisher.Flux.<AgentEvent>error(
                                    new IllegalStateException("Cancelled by caller"))
                            : agent.stream(request.getQuery(), confirmation, context,
                                    resumed == null && request.hasChatHistory()
                                            ? request.getChatOverrides().history() : List.of()))
                    .doOnNext(event -> accept(event, response, durableSteps, tokens, trace, definition))
                    .doOnCancel(agent::interrupt);
            Long timeout = request.getTimeoutMillis();
            var completion = events.then();
            if (timeout != null && timeout > 0) completion = completion.timeout(Duration.ofMillis(timeout));
            completion.block();
            if (response.getText() == null
                    && response.getStatus() != AgentResponse.Status.MAX_ITERATIONS
                    && response.getStatus() != AgentResponse.Status.AWAITING_APPROVAL) {
                throw new IllegalStateException("AgentScope execution ended without a terminal result");
            }
            if (response.getStatus() == AgentResponse.Status.AWAITING_APPROVAL) {
                AgentScopeCallBudget budget = context.get("callBudget");
                response.setCheckpoint(new io.aigoodle.agent.api.AgentCheckpoint(
                        "AGENTSCOPE",
                        JsonUtils.toJson(new ApprovalOwner(
                                UserContextHolder.currentUserId(),
                                budget == null ? 0 : budget.modelCount(),
                                budget == null ? 0 : budget.toolCount(),
                                definition.getResourceTenantId(),
                                runObservation.context()))));
                terminal = AgentRunStatus.WAITING_APPROVAL;
            }
            if (response.getStatus() == AgentResponse.Status.MAX_ITERATIONS) terminal = AgentRunStatus.MAX_ITERATIONS;
            if (request.getChatArtifactTurn() != null) {
                projectedAnswer = request.answerForMemory(response.getText());
                agent.projectReply(context, response.getText(), projectedAnswer);
            }
        } catch (RuntimeException exception) {
            response.setStatus(AgentResponse.Status.FAILED);
            response.setError(exception.getMessage());
            boolean timedOut = false;
            boolean maximumIterations = false;
            boolean interrupted = Thread.currentThread().isInterrupted();
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.util.concurrent.TimeoutException) timedOut = true;
                if (cause instanceof InterruptedException
                        || cause instanceof java.util.concurrent.CancellationException) interrupted = true;
                if (cause instanceof PlatformException platform && "agent_max_iterations".equals(platform.getCode())) {
                    maximumIterations = true;
                }
            }
            terminal = timedOut
                    ? AgentRunStatus.TIMED_OUT
                    : interrupted ? AgentRunStatus.CANCELLED : AgentRunStatus.FAILED;
            if (maximumIterations) {
                response.stopAfterMaxIterations(definition.getMaxIterations());
                terminal = AgentRunStatus.MAX_ITERATIONS;
            }
        }
        try {
            runStore.appendEvent(tenant, runId, "RUN_USAGE", JsonUtils.toJson(response.getUsage()));
            runObservation.outputs(java.util.Collections.singletonMap(
                    "usage", JsonUtils.mapper().convertValue(response.getUsage(), java.util.Map.class)));
            runObservation.end(
                    active.cancelled
                            ? "cancelled"
                            : terminal == AgentRunStatus.COMPLETED
                                    ? "success"
                                    : terminal == AgentRunStatus.WAITING_APPROVAL ? "waiting" : "error",
                    response.getError());
            synchronized (active) {
                if (active.cancelled) {
                    response.setStatus(AgentResponse.Status.FAILED);
                    response.setError("Cancelled by caller");
                } else {
                    runStore.transition(tenant, runId, terminal, response, response.getError());
                }
            }
        } finally {
            activeRuns.remove(activeKey, active);
        }
        if (memory != null) {
            try {
                String memoryAnswer = request.getChatArtifactTurn() == null ? response.getText() : projectedAnswer;
                var submission = io.aigoodle.memory.MemoryManager.submissionMetadata(request.getVariables());
                if (!submission.isEmpty()) {
                    if (Boolean.TRUE.equals(context.get("sdkMemory"))
                            || !definition.isMemoryEnabled()
                            || active.cancelled
                            || response.getStatus() != AgentResponse.Status.COMPLETED) {
                        memory.rememberTranscriptWithMetadata(
                                tenant,
                                io.aigoodle.memory.MemoryIdentity.owner(conversation),
                                conversation,
                                request.getQuery(),
                                memoryAnswer,
                                definition.getId(),
                                submission);
                    } else {
                        memory.rememberExchangeWithMetadata(
                                tenant,
                                io.aigoodle.memory.MemoryIdentity.owner(conversation),
                                conversation,
                                request.getQuery(),
                                memoryAnswer,
                                definition.getId(),
                                null,
                                submission);
                    }
                } else if (Boolean.TRUE.equals(context.get("sdkMemory"))
                        || !definition.isMemoryEnabled()
                        || active.cancelled
                        || response.getStatus() != AgentResponse.Status.COMPLETED) {
                    memory.rememberTranscript(
                            tenant,
                            io.aigoodle.memory.MemoryIdentity.owner(conversation),
                            conversation,
                            request.getQuery(),
                            memoryAnswer,
                            definition.getId());
                } else
                    memory.rememberExchange(
                            tenant,
                            io.aigoodle.memory.MemoryIdentity.owner(conversation),
                            conversation,
                            request.getQuery(),
                            memoryAnswer,
                            definition.getId());
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(AgentScopeRuntime.class)
                        .warn("AgentScope personal memory write failed", failure);
            }
        }
        return response;
    }

    static String key(String... parts) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(JsonUtils.toJson(java.util.Arrays.asList(parts)).getBytes(StandardCharsets.UTF_8));
    }

    private static void accept(
            AgentEvent event,
            AgentResponse response,
            Consumer<AgentStep> listener,
            Consumer<String> tokens,
            ToolEventTrace trace,
            AgentDefinition definition) {
        trace.accumulate(event);
        if (event instanceof TextBlockDeltaEvent delta && tokens != null) tokens.accept(delta.getDelta());
        if (event instanceof ModelCallStartEvent) response.setIterations(response.getIterations() + 1);
        if (event instanceof ExceedMaxItersEvent exceeded) response.stopAfterMaxIterations(exceeded.getMaxIters());
        if (event instanceof RequireExternalExecutionEvent) {
            throw new PlatformException(
                    "agent_external_execution_required",
                    "AgentScope execution requires an external continuation",
                    null);
        }
        AgentStep step = null;
        if (event instanceof RequireUserConfirmEvent confirmationEvent) {
            response.awaitApprovals(AgentScopeApprovalBridge.pending(confirmationEvent, definition));
            step = AgentStep.of(AgentStep.Kind.APPROVAL, JsonUtils.toJson(response.getPendingApprovals()));
        } else if (event instanceof AgentResultEvent result) {
            if (response.getStatus() != AgentResponse.Status.MAX_ITERATIONS
                    && response.getStatus() != AgentResponse.Status.AWAITING_APPROVAL) {
                var message = result.getResult();
                String answer = definition.getOutputSchema() != null && message.hasStructuredData()
                        ? JsonUtils.toJson(message.getStructuredData(Object.class))
                        : message.getTextContent();
                response.complete(answer);
                step = AgentStep.of(AgentStep.Kind.FINAL, answer);
            }
        } else if (event instanceof ToolCallEndEvent tool) {
            step = AgentStep.action(tool.getToolCallName(), trace.takeInput(tool.getToolCallId()));
        } else if (event instanceof ToolResultEndEvent tool) {
            step = AgentStep.observation(
                    trace.takeOutput(tool.getToolCallId(), tool.getToolCallName() + ": " + tool.getState()));
        }
        if (step != null) {
            response.addStep(step);
            if (listener != null) listener.accept(step);
        }
    }

    /** SDK argument/result fragments are correlated by call ID, including parallel calls. */
    private static final class ToolEventTrace {
        private final Map<String, StringBuilder> inputs = new java.util.HashMap<>();
        private final Map<String, StringBuilder> outputs = new java.util.HashMap<>();

        void accumulate(AgentEvent event) {
            if (event instanceof ToolCallDeltaEvent delta) {
                append(inputs, delta.getToolCallId(), delta.getDelta());
            } else if (event instanceof ToolResultTextDeltaEvent delta) {
                append(outputs, delta.getToolCallId(), delta.getDelta());
            } else if (event instanceof ToolResultDataDeltaEvent delta) {
                append(outputs, delta.getToolCallId(), JsonUtils.toJson(delta.getData()));
            }
        }

        private static void append(Map<String, StringBuilder> fragments, String id, String delta) {
            if (delta != null)
                fragments.computeIfAbsent(id, ignored -> new StringBuilder()).append(delta);
        }

        String takeInput(String id) {
            var value = inputs.remove(id);
            return value == null ? null : value.toString();
        }

        String takeOutput(String id, String fallback) {
            var value = outputs.remove(id);
            return value == null ? fallback : value.toString();
        }
    }
}
