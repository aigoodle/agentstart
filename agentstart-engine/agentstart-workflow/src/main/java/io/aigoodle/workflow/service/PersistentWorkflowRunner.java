package io.aigoodle.workflow.service;

import com.fasterxml.jackson.core.type.TypeReference;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.chat.WorkflowTaskCard;
import io.aigoodle.workflow.engine.NodeExecutionStatus;
import io.aigoodle.workflow.engine.OrganizationTaskContract;
import io.aigoodle.workflow.graph.NodeType;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.engine.WorkflowExecutionEventType;
import io.aigoodle.workflow.engine.WorkflowExecutionObserver;
import io.aigoodle.workflow.engine.WorkflowResumeState;
import io.aigoodle.workflow.engine.WorkflowRunOptions;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.engine.WorkflowRunStatus;
import io.aigoodle.workflow.entity.WorkflowCheckpointEntity;
import io.aigoodle.workflow.entity.WorkflowRunNodeEntity;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutionPolicy;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.variable.VariablePool;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Starts and resumes executions whose state is committed after every terminal node. */
public class PersistentWorkflowRunner {

    private static final Duration DEFAULT_LEASE = Duration.ofSeconds(30);
    private static final ScheduledExecutorService LEASE_HEARTBEATS =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "workflow-lease-heartbeat");
                thread.setDaemon(true);
                return thread;
            });
    private final WorkflowEngine engine;
    private final WorkflowCheckpointStore store;
    private final WorkflowGraphCodec graphCodec = new WorkflowGraphCodec();
    private final String instanceId;
    private final Duration leaseDuration;
    private final HumanInteractionStore humanInteractions;
    private final WorkflowRuntimeMetrics metrics;
    private WorkflowRunStore runHistory;
    private java.util.function.Supplier<OrganizationTaskBridge> organization = () -> null;

    private java.util.function.Supplier<AppService> applications = () -> null;

    public void setApplications(java.util.function.Supplier<AppService> applications) {
        this.applications = applications;
    }

    public void setOrganizationTasks(java.util.function.Supplier<OrganizationTaskBridge> organization) {
        this.organization = organization;
    }

    private OrganizationTaskBridge organization() {
        var bridge = organization.get();
        if (bridge == null)
            throw new PlatformException("organization_unavailable", "组织任务服务未启用", null);
        return bridge;
    }

    void validateOrganization(String tenantId, WorkflowGraph graph) {
        for (NodeDef node : graph.getNodes()) {
            if (node.getType() == NodeType.ORG_TASK) organization().validate(tenantId, node.getData());
        }
    }

    /** Public run controls are scoped to the original requester. Workers use the internal runner. */
    void checkOrganizationOperator(String tenantId, String runId) {
        WorkflowCheckpointEntity checkpoint;
        try {
            checkpoint = store.require(tenantId, runId);
        } catch (PlatformException missing) {
            if ("checkpoint_not_found".equals(missing.getCode())) return;
            throw missing;
        }
        checkOrganizationOperator(tenantId, JsonUtils.parseMap(checkpoint.getGraphJson()));
    }

    private static void checkOrganizationOperator(String tenantId, Map<String, Object> metadata) {
        if (!Boolean.TRUE.equals(metadata.get("_organizationDispatch"))) return;
        var caller = UserContextHolder.get();
        if (caller == null || caller.getPrincipalType() != PrincipalType.USER || !tenantId.equals(caller.getTenantId())
                || !hasText(caller.getUserId()) || !caller.getUserId().equals(metadata.get("_executionUserId")))
            throw new PlatformException("run_access_denied", "仅发起人可控制组织流程", null);
    }

    private static boolean organizationWait(WorkflowCheckpointEntity checkpoint) {
        return NodeType.ORG_TASK.name().equals(checkpoint.getWaitType());
    }

    private static void rejectOrganizationSignal(WorkflowCheckpointEntity checkpoint) {
        if (organizationWait(checkpoint))
            throw new PlatformException("resume_forbidden", "组织任务只能通过实名任务操作完成", null);
    }

    /**
     * Internal call only. The bridge first locks/checks the current assignment and attempt in
     * this same transaction. Returning successfully means the continuation is durably queued.
     */
    public void acceptOrganizationTask(
            String tenantId, String runId, String nodeId, String waitId, String workItemId,
            long assignmentRevision, String actorId, Map<String, Object> outputs) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive())
            throw new IllegalStateException("Organization completion requires the task transaction");
        WorkflowCheckpointEntity checkpoint = store.require(tenantId, runId);
        if (!WorkflowRunStatus.WAITING.name().equals(checkpoint.getStatus()) || !organizationWait(checkpoint)
                || !hasText(actorId) || assignmentRevision < 1 || !hasText(workItemId)
                || !workItemId.equals(JsonUtils.parseMap(checkpoint.getInputSchemaJson()).get("workItemId"))
                || !hasText(nodeId) || !nodeId.equals(checkpoint.getResumeNodeId())
                || !hasText(waitId) || !waitId.equals(checkpoint.getCorrelationKey()))
            throw new PlatformException("organization_wait_conflict", "当前任务与流程等待不匹配", null);
        if (checkpoint.getWaitExpiresAt() == null || !checkpoint.getWaitExpiresAt().isAfter(LocalDateTime.now()))
            throw new PlatformException("resume_expired", "组织任务已过期", null);
        NodeDef node = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class).node(nodeId);
        if (node.getType() != NodeType.ORG_TASK)
            throw new PlatformException("organization_wait_conflict", "等待节点类型不一致", null);
        var payload = OrganizationTaskContract.completion(node, workItemId, outputs);
        if (!prepareResume(checkpoint, node, payload, "org:" + waitId + ":" + assignmentRevision, actorId))
            throw new PlatformException("organization_wait_conflict", "组织任务已提交", null);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                // RUNNING is durable. The stale-lease scanner retries if this process exits here.
                Thread.startVirtualThread(() -> {
                    try {
                        PersistentWorkflowRunner.this.resume(tenantId, runId, WorkflowRunOptions.defaults());
                    } catch (RuntimeException failure) {
                        System.getLogger(PersistentWorkflowRunner.class.getName()).log(
                                System.Logger.Level.WARNING, "Organization workflow resume pending: " + runId, failure);
                    }
                });
            }
        });
    }

    /** Keep history current even when recovery finishes without an attached transport. */
    public void setRunHistoryMapper(io.aigoodle.workflow.mapper.WorkflowRunMapper mapper) {
        this.runHistory = new WorkflowRunStore(mapper);
    }

    private io.aigoodle.artifact.ArtifactService artifacts;
    private org.springframework.beans.factory.ObjectProvider<io.aigoodle.connector.registry.ConnectorRegistry>
            artifactRegistry;

    public void setArtifactRecovery(
            io.aigoodle.artifact.ArtifactService artifacts,
            org.springframework.beans.factory.ObjectProvider<io.aigoodle.connector.registry.ConnectorRegistry>
                    registry) {
        this.artifacts = artifacts;
        this.artifactRegistry = registry;
    }

    private boolean hasConfirmedGeneration(WorkflowCheckpointEntity checkpoint, WorkflowGraph graph, String nodeId) {
        if (artifacts == null || artifactRegistry == null || artifactRegistry.getIfAvailable() == null) return false;
        var node = graph.node(nodeId);
        if (node == null) return false;
        String plugin = node.getType() == io.aigoodle.workflow.graph.NodeType.VIDEO_GENERATION
                ? "media.video"
                : node.getString("connectorId");
        if (node.getType() != io.aigoodle.workflow.graph.NodeType.VIDEO_GENERATION
                && !"plugin".equals(node.getString("provider"))) return false;
        String action = node.getType() == io.aigoodle.workflow.graph.NodeType.VIDEO_GENERATION
                ? "generate"
                : node.getString("actionId");
        var definition = artifactRegistry.getObject().get(new io.aigoodle.connector.ConnectorKey("plugin", plugin));
        Object owner = JsonUtils.parseMap(checkpoint.getGraphJson()).get("_executionUserId");
        return artifacts.hasGenerationReceipt(
                checkpoint.getTenantId(),
                owner == null ? null : owner.toString(),
                checkpoint.getRunId() + ":" + nodeId,
                plugin + ":" + action + ":" + definition.version());
    }

    private record StreamBinding(Consumer<StepRecord> steps, ChatStreamSink sink) {}

    private final Map<String, StreamBinding> streamBindings = new ConcurrentHashMap<>();

    public void detachStream(String runId) {
        streamBindings.remove(runId);
    }

    private final Map<String, ActiveRun> activeRuns = new ConcurrentHashMap<>();

    public PersistentWorkflowRunner(WorkflowEngine engine, WorkflowCheckpointStore store) {
        this(engine, store, "workflow-" + UUID.randomUUID(), DEFAULT_LEASE, null, WorkflowRuntimeMetrics.NOOP);
    }

    public PersistentWorkflowRunner(
            WorkflowEngine engine, WorkflowCheckpointStore store, HumanInteractionStore humanInteractions) {
        this(
                engine,
                store,
                "workflow-" + UUID.randomUUID(),
                DEFAULT_LEASE,
                humanInteractions,
                WorkflowRuntimeMetrics.NOOP);
    }

    PersistentWorkflowRunner(WorkflowEngine engine, WorkflowCheckpointStore store, String instanceId) {
        this(engine, store, instanceId, DEFAULT_LEASE, null, WorkflowRuntimeMetrics.NOOP);
    }

    public PersistentWorkflowRunner(
            WorkflowEngine engine, WorkflowCheckpointStore store, String instanceId, Duration leaseDuration) {
        this(engine, store, instanceId, leaseDuration, null, WorkflowRuntimeMetrics.NOOP);
    }

    public PersistentWorkflowRunner(
            WorkflowEngine engine,
            WorkflowCheckpointStore store,
            String instanceId,
            Duration leaseDuration,
            HumanInteractionStore humanInteractions) {
        this(engine, store, instanceId, leaseDuration, humanInteractions, WorkflowRuntimeMetrics.NOOP);
    }

    public PersistentWorkflowRunner(
            WorkflowEngine engine,
            WorkflowCheckpointStore store,
            String instanceId,
            Duration leaseDuration,
            HumanInteractionStore humanInteractions,
            WorkflowRuntimeMetrics metrics) {
        this.engine = engine;
        this.store = store;
        this.instanceId = instanceId;
        this.leaseDuration = leaseDuration;
        this.humanInteractions = humanInteractions;
        this.metrics = metrics == null ? WorkflowRuntimeMetrics.NOOP : metrics;
    }

    public WorkflowRunResult start(
            String tenantId,
            String workflowId,
            String graphVersion,
            WorkflowGraph graph,
            Map<String, Object> inputs,
            String conversationId,
            WorkflowRunOptions options) {
        return start(tenantId, workflowId, graphVersion, graph, inputs, conversationId, options, null, null);
    }

    public WorkflowRunResult start(
            String tenantId,
            String workflowId,
            String graphVersion,
            WorkflowGraph graph,
            Map<String, Object> inputs,
            String conversationId,
            WorkflowRunOptions options,
            Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink) {
        String runId =
                options.runId() == null ? com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr() : options.runId();
        engine.validate(graph);
        WorkflowCheckpointEntity checkpoint =
                initialCheckpoint(tenantId, workflowId, graphVersion, graph, inputs, conversationId, runId);
        // This metadata is written from trusted Java options, never from request inputs.
        Map<String, Object> durableGraph = JsonUtils.parseMap(checkpoint.getGraphJson());
        boolean liveOrganization = OrganizationTaskContract.contains(graph)
                && hasText(workflowId) && hasText(graphVersion) && !"draft".equalsIgnoreCase(graphVersion);
        if (liveOrganization) {
            var user = UserContextHolder.get();
            if (!hasText(tenantId) || user == null || user.getPrincipalType() != PrincipalType.USER
                    || !hasText(user.getUserId()) || !tenantId.equals(user.getTenantId())
                    || (hasText(options.resourceTenantId()) && !tenantId.equals(options.resourceTenantId())))
                throw new PlatformException("organization_forbidden", "组织任务仅支持当前租户已发布的流程", null);
            organization();
            durableGraph.put("_organizationDispatch", true);
        }
        durableGraph.put("_resourceTenantId", options.resourceTenantId());
        durableGraph.put("_metricsAppId", options.appId());
        if (UserContextHolder.get() != null) durableGraph.put("_executionUserId", UserContextHolder.currentUserId());
        checkpoint.setGraphJson(JsonUtils.toJson(durableGraph));
        ExecutionContext policyContext = ExecutionContext.start(inputs, conversationId, null, runId);
        List<WorkflowRunNodeEntity> nodes = graph.getNodes().stream()
                .map(node -> initialNode(runId, node, engine.executionPolicy(node, policyContext)))
                .toList();
        store.create(checkpoint, nodes);
        WorkflowRunOptions identified = options.withRunId(runId);
        if (chatSink != null) streamBindings.put(runId, new StreamBinding(stepListener, chatSink));
        activeRuns.put(runId, new ActiveRun(checkpoint.getTenantId(), identified.cancellationToken()));
        try {
            return advance(checkpoint, graph, inputs, WorkflowResumeState.empty(), identified, stepListener, chatSink);
        } catch (RuntimeException failure) {
            detachStream(runId);
            throw failure;
        } finally {
            activeRuns.remove(runId);
        }
    }

    /** Original personal memory authority survives public-form submissions and asynchronous resumes. */
    String personalMemoryOwner(String tenantId, String runId) {
        var checkpoint = store.require(tenantId, runId);
        Object owner = JsonUtils.parseMap(checkpoint.getInputsJson()).get("_memory_owner_id");
        return owner == null ? null : String.valueOf(owner);
    }

    /** Reads local durable state only; it never resumes execution or calls a vendor. */
    public WorkflowRunSnapshot snapshot(String tenantId, String runId) {
        var checkpoint = store.require(tenantId, runId);
        var metadata = JsonUtils.parseMap(checkpoint.getGraphJson());
        checkOrganizationOperator(tenantId, metadata);
        if (metadata.get("_executionUserId") instanceof String owner
                && !owner.equals(UserContextHolder.currentUserId()))
            throw new PlatformException("run_access_denied", "Workflow run belongs to another user", null);
        var graph = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class);
        var definitions = graph.getNodes().stream().collect(java.util.stream.Collectors.toMap(NodeDef::getId, n -> n));
        var steps = new ArrayList<StepRecord>();
        var outputs = new LinkedHashMap<String, Object>();
        // Recovery may have advanced on a different worker. Reuse this read to discover
        // new media nodes without attaching private invocation data to the public progress event.
        var cards = new LinkedHashMap<String, WorkflowTaskCard>();
        var pool = new VariablePool();
        if (checkpoint.getResumeNodeId() != null)
            pool.restore(JsonUtils.parse(
                    checkpoint.getVariablePoolJson(), new TypeReference<Map<String, Map<String, Object>>>() {}));
        var nodes = new ArrayList<>(store.nodes(tenantId, runId));
        nodes.sort(java.util.Comparator.comparing(
                WorkflowRunNodeEntity::getStartedAt,
                java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())));
        for (var node : nodes) {
            var definition = definitions.get(node.getNodeId());
            if (definition == null) continue;
            if (Set.of("RUNNING", "RETRYING", "WAITING", "COMPLETED", "FAILED").contains(node.getStatus())) {
                var card = WorkflowTaskCard.resolve(definition, pool);
                if (card != null) cards.put(node.getNodeId(), card);
            }
            if (!Set.of("COMPLETED", "FAILED", "CANCELLED").contains(node.getStatus())) continue;
            var values = node.getOutputsJson() == null
                    ? Map.<String, Object>of()
                    : JsonUtils.parseMap(node.getOutputsJson());
            var value = NodeResult.empty();
            value.getOutputs().putAll(values);
            value.setFailed(!"COMPLETED".equals(node.getStatus()));
            value.setError(node.getError());
            var elapsed = node.getStartedAt() != null && node.getFinishedAt() != null
                    ? Math.max(
                            0,
                            java.time.Duration.between(node.getStartedAt(), node.getFinishedAt())
                                    .toMillis())
                    : 0;
            var step = StepRecord.completed(
                    definition,
                    value,
                    elapsed,
                    node.getAttempt() == null ? 1 : node.getAttempt(),
                    instant(node.getStartedAt()),
                    instant(node.getFinishedAt()));
            step.setTraceId(node.getTraceId());
            step.setSpanId(node.getSpanId());
            step.setTokenCount(node.getTokenCount());
            step.setCost(node.getCost());
            steps.add(step);
            if (definition.getType() == io.aigoodle.workflow.graph.NodeType.END) outputs.putAll(values);
        }
        var result = WorkflowRunResult.forRun(runId, steps);
        var status = WorkflowRunStatus.valueOf(checkpoint.getStatus());
        result.terminate(status, checkpoint.getInterruptReason(), outputs);
        if (status == WorkflowRunStatus.SUCCEEDED) result.succeed(outputs);
        var progress = new LinkedHashMap<String, Object>();
        progress.put("run_id", runId);
        progress.put("status", status.name());
        if (checkpoint.getResumeNodeId() != null) {
            String nodeId = checkpoint.getResumeNodeId();
            progress.put("node_id", nodeId);
            var namespace = pool.namespace(nodeId);
            var envelope = namespace.get("_pluginTask") instanceof Map<?, ?> map ? map : Map.of();
            var task = envelope.get("task") instanceof Map<?, ?> map ? map : Map.of();
            if (task.get("id") != null) progress.put("task_id", task.get("id"));
            if (task.get("state") instanceof Map<?, ?> state) {
                for (String key : List.of("status", "message", "updated_at", "poll_attempts"))
                    if (state.get(key) != null) progress.put(key, state.get(key));
            }
        }
        if (status == WorkflowRunStatus.WAITING) {
            var type = io.aigoodle.workflow.graph.NodeType.valueOf(checkpoint.getWaitType());
            result.waiting(
                    checkpoint.getResumeNodeId(),
                    new io.aigoodle.workflow.node.WorkflowWaitRequest(
                            type,
                            checkpoint.getCorrelationKey(),
                            JsonUtils.parseMap(checkpoint.getInputSchemaJson()),
                            instant(checkpoint.getWaitExpiresAt()),
                            instant(checkpoint.getWakeAt()),
                            null),
                    outputs);
        }
        return new WorkflowRunSnapshot(result, progress, cards);
    }

    private static java.time.Instant instant(LocalDateTime value) {
        return value == null ? null : value.atZone(ZoneId.systemDefault()).toInstant();
    }

    public WorkflowRunResult resume(String tenantId, String runId, WorkflowRunOptions options) {
        WorkflowCheckpointEntity checkpoint = store.require(tenantId, runId);
        WorkflowRunStatus durableStatus = WorkflowRunStatus.valueOf(checkpoint.getStatus());
        if (durableStatus == WorkflowRunStatus.WAITING) {
            throw new PlatformException(
                    "resume_signal_required", "Waiting run must be resumed with its token or correlated event", null);
        }
        if (durableStatus == WorkflowRunStatus.SUCCEEDED
                || durableStatus == WorkflowRunStatus.CANCELLED
                || durableStatus == WorkflowRunStatus.TIMED_OUT
                || durableStatus == WorkflowRunStatus.CANCELLING
                || durableStatus == WorkflowRunStatus.PAUSING) {
            throw new PlatformException(
                    "run_not_resumable", "Run " + runId + " cannot resume from " + durableStatus, null);
        }
        WorkflowGraph graph = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class);
        List<WorkflowRunNodeEntity> nodes = store.nodes(tenantId, runId);
        Map<String, Map<String, Object>> savedPool =
                JsonUtils.parse(checkpoint.getVariablePoolJson(), new TypeReference<>() {});
        List<String> unsafe = nodes.stream()
                .filter(node -> (NodeExecutionStatus.RUNNING.name().equals(node.getStatus())
                                || NodeExecutionStatus.FAILED.name().equals(node.getStatus()))
                        && (Boolean.FALSE.equals(node.getResumable())
                                || savedPool
                                        .getOrDefault(node.getNodeId(), Map.of())
                                        .containsKey("_activeChildBindings")
                                || savedPool
                                        .getOrDefault(node.getNodeId(), Map.of())
                                        .containsKey("_childAgentRuns")))
                .map(WorkflowRunNodeEntity::getNodeId)
                .filter(nodeId -> !hasConfirmedGeneration(checkpoint, graph, nodeId))
                .toList();
        if (!unsafe.isEmpty()) {
            throw new PlatformException(
                    "unsafe_resume", "Non-resumable side-effect nodes require reconciliation: " + unsafe, null);
        }
        WorkflowResumeState resume = resumeState(checkpoint, nodes);
        Map<String, Object> inputs = JsonUtils.parseMap(checkpoint.getInputsJson());
        WorkflowRunOptions identified = options.withRunId(runId);
        activeRuns.put(runId, new ActiveRun(tenantId, identified.cancellationToken()));
        try {
            return advance(checkpoint, graph, inputs, resume, identified, null, null);
        } finally {
            activeRuns.remove(runId);
        }
    }

    public boolean cancel(String tenantId, String runId, String reason) {
        String cancellationReason = reason == null ? "Cancelled by user" : reason;
        boolean persisted = store.requestCancellation(tenantId, runId, cancellationReason, this::organization);
        ActiveRun active = activeRuns.get(runId);
        if (active != null && active.tenantId().equals(tenantId)) active.token().cancel(cancellationReason);
        if (persisted) {
            var cancelled = store.require(tenantId, runId);
            if (WorkflowRunStatus.CANCELLED.name().equals(cancelled.getStatus())) cleanupWait(cancelled);
        }
        return persisted;
    }

    public boolean cancelLocal(String tenantId, String runId, String reason) {
        ActiveRun active = activeRuns.get(runId);
        return active != null
                && active.tenantId().equals(tenantId)
                && active.token().cancel(reason);
    }

    public boolean pause(String tenantId, String runId, String reason) {
        String pauseReason = reason == null ? "Paused by user" : reason;
        boolean persisted = store.requestPause(tenantId, runId, pauseReason);
        ActiveRun active = activeRuns.get(runId);
        if (active != null && active.tenantId().equals(tenantId)) active.token().pause(pauseReason);
        return persisted;
    }

    public boolean pauseLocal(String tenantId, String runId, String reason) {
        ActiveRun active = activeRuns.get(runId);
        return active != null
                && active.tenantId().equals(tenantId)
                && active.token().pause(reason);
    }

    public WorkflowSignalResult signal(
            String tenantId,
            String runId,
            String resumeToken,
            String eventId,
            Map<String, Object> payload,
            WorkflowRunOptions options) {
        WorkflowCheckpointEntity checkpoint = store.require(tenantId, runId);
        rejectOrganizationSignal(checkpoint);
        if (!WorkflowRunStatus.WAITING.name().equals(checkpoint.getStatus())) {
            return new WorkflowSignalResult(false, true, null);
        }
        CurrentUser user = UserContextHolder.get();
        if (user == null || !tenantId.equals(user.getTenantId())) {
            throw new PlatformException("resume_forbidden", "Authenticated tenant user is required", null);
        }
        verifyResumeToken(checkpoint, resumeToken);
        if (checkpoint.getWaitExpiresAt() != null
                && checkpoint.getWaitExpiresAt().isBefore(LocalDateTime.now())) {
            throw new PlatformException("resume_expired", "Resume token has expired", null);
        }
        WorkflowGraph graph = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class);
        NodeDef waitingNode = graph.node(checkpoint.getResumeNodeId());
        authorize(
                waitingNode,
                user,
                checkpoint.getInterruptReason() != null
                        && checkpoint.getInterruptReason().startsWith("Escalated approval"));
        validatePayload(checkpoint.getInputSchemaJson(), payload);
        String stableEventId = hasText(eventId) ? eventId : UUID.randomUUID().toString();
        if (!prepareResume(checkpoint, waitingNode, payload, stableEventId, user.getUserId())) {
            return new WorkflowSignalResult(false, true, null);
        }
        WorkflowRunResult result = resume(tenantId, runId, options);
        return new WorkflowSignalResult(true, false, result);
    }

    /** Trusted resume used after a bearer interaction token has been verified by HumanInteractionService. */
    public WorkflowSignalResult signalTrusted(
            String tenantId,
            String runId,
            String eventId,
            Map<String, Object> payload,
            String actor,
            WorkflowRunOptions options) {
        WorkflowCheckpointEntity checkpoint = store.require(tenantId, runId);
        rejectOrganizationSignal(checkpoint);
        if (!WorkflowRunStatus.WAITING.name().equals(checkpoint.getStatus())) {
            return new WorkflowSignalResult(false, true, null);
        }
        if (checkpoint.getWaitExpiresAt() != null
                && checkpoint.getWaitExpiresAt().isBefore(LocalDateTime.now())) {
            throw new PlatformException("resume_expired", "Human interaction has expired", null);
        }
        WorkflowGraph graph = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class);
        NodeDef waitingNode = graph.node(checkpoint.getResumeNodeId());
        validatePayload(checkpoint.getInputSchemaJson(), payload);
        String stableEventId = hasText(eventId) ? eventId : UUID.randomUUID().toString();
        if (!prepareResume(checkpoint, waitingNode, payload, stableEventId, actor)) {
            return new WorkflowSignalResult(false, true, null);
        }
        return new WorkflowSignalResult(true, false, resume(tenantId, runId, options));
    }

    public WorkflowSignalResult signalByCorrelation(
            String tenantId,
            String correlationKey,
            String resumeToken,
            String eventId,
            Map<String, Object> payload,
            WorkflowRunOptions options) {
        List<WorkflowCheckpointEntity> matches = store.waitingByCorrelation(tenantId, correlationKey);
        if (matches.isEmpty()) return new WorkflowSignalResult(false, false, null);
        if (matches.size() > 1)
            throw new PlatformException(
                    "ambiguous_correlation_key", "Correlation key matches more than one waiting run", null);
        return signal(tenantId, matches.getFirst().getRunId(), resumeToken, eventId, payload, options);
    }

    /** Called by the recovery scanner; lease/CAS make this safe across instances. */
    public WorkflowRunResult wakeSleep(WorkflowCheckpointEntity checkpoint) {
        if (!WorkflowRunStatus.WAITING.name().equals(checkpoint.getStatus())
                || !io.aigoodle.workflow.graph.NodeType.SLEEP_UNTIL.name().equals(checkpoint.getWaitType())) {
            return null;
        }
        WorkflowGraph graph = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class);
        NodeDef node = graph.node(checkpoint.getResumeNodeId());
        String eventId = "wake:" + checkpoint.getRunId() + ":" + checkpoint.getCheckpointVersion();
        if (!prepareResume(
                checkpoint, node, Map.of("wokeAt", java.time.Instant.now().toString()), eventId, "system:scheduler"))
            return null;
        return resume(checkpoint.getTenantId(), checkpoint.getRunId(), WorkflowRunOptions.defaults());
    }

    public boolean timeoutWait(WorkflowCheckpointEntity checkpoint) {
        if (!WorkflowRunStatus.WAITING.name().equals(checkpoint.getStatus())) return false;
        WorkflowGraph graph = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class);
        NodeDef waitingNode = graph.node(checkpoint.getResumeNodeId());
        if (waitingNode.getType() == io.aigoodle.workflow.graph.NodeType.APPROVAL
                && "ESCALATE".equalsIgnoreCase(waitingNode.getString("timeoutStrategy", "TIMEOUT"))) {
            checkpoint.setCorrelationKey(waitingNode.getString("escalationCorrelationKey"));
            checkpoint.setWaitExpiresAt(null);
            checkpoint.setInterruptReason("Escalated approval at node " + waitingNode.getId());
            try {
                store.transition(checkpoint, checkpoint.getCheckpointVersion(), WorkflowExecutionEventType.RUN_WAITING);
                return true;
            } catch (PlatformException conflict) {
                if ("checkpoint_conflict".equals(conflict.getCode())) return false;
                throw conflict;
            }
        }
        checkpoint.setStatus(WorkflowRunStatus.TIMED_OUT.name());
        checkpoint.setInterruptReason("Wait expired at node " + checkpoint.getResumeNodeId());
        try {
            if (organizationWait(checkpoint)) {
                store.organizationTransition(checkpoint, WorkflowExecutionEventType.RUN_TIMED_OUT, () ->
                        organization().close(checkpoint.getTenantId(), checkpoint.getRunId(),
                                checkpoint.getResumeNodeId(), checkpoint.getCorrelationKey(), "EXPIRED"));
            } else store.transition(checkpoint, checkpoint.getCheckpointVersion(), WorkflowExecutionEventType.RUN_TIMED_OUT);
            cleanupWait(checkpoint);
            return true;
        } catch (PlatformException conflict) {
            if ("checkpoint_conflict".equals(conflict.getCode())) return false;
            throw conflict;
        }
    }

    private void cleanupWait(WorkflowCheckpointEntity checkpoint) {
        if (humanInteractions != null)
            humanInteractions.cancelWaiting(
                    checkpoint.getTenantId(),
                    checkpoint.getRunId(),
                    WorkflowRunStatus.TIMED_OUT.name().equals(checkpoint.getStatus()) ? "EXPIRED" : "CANCELLED");
        try {
            WorkflowGraph graph = JsonUtils.parse(checkpoint.getGraphJson(), WorkflowGraph.class);
            Map<String, Map<String, Object>> pool =
                    JsonUtils.parse(checkpoint.getVariablePoolJson(), new TypeReference<>() {});
            for (var entry : pool.entrySet()) {
                if (entry.getValue().get("_pluginTask") == null
                        && entry.getValue().get("_agentRunId") == null
                        && entry.getValue().get("_a2aPeer") == null
                        && entry.getValue().get("_childAgentRuns") == null
                        && entry.getValue().get("_activeChildBindings") == null) continue;
                try {
                    Object owner = JsonUtils.parseMap(checkpoint.getGraphJson()).get("_executionUserId");
                    var principal = CurrentUser.builder()
                            .tenantId(checkpoint.getTenantId())
                            .userId(owner == null ? null : owner.toString())
                            .build();
                    UserContextHolder.runAs(
                            principal, () -> engine.cancelWaiting(graph.node(entry.getKey()), entry.getValue()));
                } catch (RuntimeException failure) {
                    org.slf4j.LoggerFactory.getLogger(PersistentWorkflowRunner.class)
                            .warn(
                                    "External task cancellation pending for workflow {} node {}",
                                    checkpoint.getRunId(),
                                    entry.getKey());
                }
            }
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(PersistentWorkflowRunner.class)
                    .warn(
                            "External wait cleanup failed for workflow {} ({}); external task may still be running",
                            checkpoint.getRunId(),
                            failure.getClass().getSimpleName());
        }
    }

    private boolean prepareResume(
            WorkflowCheckpointEntity checkpoint,
            NodeDef waitingNode,
            Map<String, Object> payload,
            String eventId,
            String resumedBy) {
        Map<String, Map<String, Object>> pool = JsonUtils.parse(
                checkpoint.getVariablePoolJson(), new TypeReference<Map<String, Map<String, Object>>>() {});
        Map<String, Map<String, Object>> mutablePool = new LinkedHashMap<>(pool);
        Map<String, Object> nodeValues = new LinkedHashMap<>(mutablePool.getOrDefault(waitingNode.getId(), Map.of()));
        nodeValues.put("_resume", payload == null ? Map.of() : payload);
        mutablePool.put(waitingNode.getId(), nodeValues);
        checkpoint.setVariablePoolJson(JsonUtils.toJson(mutablePool));
        checkpoint.setStatus(WorkflowRunStatus.RUNNING.name());
        checkpoint.setResumedBy(resumedBy);
        checkpoint.setResumedAt(LocalDateTime.now());
        checkpoint.setInterruptReason(null);
        String payloadHash = sha256(JsonUtils.toJson(payload == null ? Map.of() : payload));
        return store.acceptSignal(checkpoint, checkpoint.getCheckpointVersion(), eventId, payloadHash, resumedBy);
    }

    private record ActiveRun(String tenantId, io.aigoodle.workflow.engine.RunCancellationToken token) {}

    private static void verifyResumeToken(WorkflowCheckpointEntity checkpoint, String token) {
        if (!hasText(token)
                || !java.security.MessageDigest.isEqual(
                        sha256(token).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        checkpoint.getResumeTokenHash().getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            throw new PlatformException("resume_token_invalid", "Invalid resume token", null);
        }
    }

    private static void authorize(NodeDef node, CurrentUser user, boolean escalated) {
        Object users = node.get("allowedUserIds");
        if (users instanceof List<?> list && !list.isEmpty() && !list.contains(user.getUserId())) {
            throw new PlatformException("resume_forbidden", "User is not allowed to resume this node", null);
        }
        Object roles = escalated && node.get("escalationAllowedRoles") != null
                ? node.get("escalationAllowedRoles")
                : node.get("allowedRoles");
        if (roles instanceof List<?> list && !list.isEmpty()) {
            Set<String> actual = user.getRoles() == null ? Set.of() : user.getRoles();
            boolean matched = list.stream().map(String::valueOf).anyMatch(actual::contains);
            if (!matched) throw new PlatformException("resume_forbidden", "Required approval role is missing", null);
        }
    }

    @SuppressWarnings("unchecked")
    private static void validatePayload(String schemaJson, Map<String, Object> payload) {
        Map<String, Object> schema = JsonUtils.parseMap(schemaJson);
        Map<String, Object> actual = payload == null ? Map.of() : payload;
        if (schema.containsKey("x-agent-run-id")) {
            if (!(schema.get("properties") instanceof Map<?, ?> fields)
                    || fields.isEmpty()
                    || !fields.keySet().equals(actual.keySet())
                    || !actual.values().stream().allMatch(v -> "APPROVE".equals(v) || "DENY".equals(v))) {
                throw new PlatformException(
                        "resume_payload_invalid",
                        "Each pending tool requires exactly one APPROVE or DENY decision",
                        null);
            }
        }
        Object required = schema.get("required");
        if (required instanceof List<?> fields) {
            for (Object field : fields)
                if (!actual.containsKey(String.valueOf(field))) {
                    throw new PlatformException("resume_payload_invalid", "Missing required field: " + field, null);
                }
        }
        Object properties = schema.get("properties");
        if (properties instanceof Map<?, ?> definitions) {
            definitions.forEach((key, definition) -> {
                Object value = actual.get(String.valueOf(key));
                if (value == null || !(definition instanceof Map<?, ?> rule)) return;
                String type = String.valueOf(rule.get("type"));
                boolean valid =
                        switch (type) {
                            case "string" -> value instanceof String;
                            case "boolean" -> value instanceof Boolean;
                            case "number", "integer" -> value instanceof Number;
                            case "object" -> value instanceof Map<?, ?>;
                            case "array" -> value instanceof List<?>;
                            default -> true;
                        };
                if (!valid)
                    throw new PlatformException("resume_payload_invalid", "Field " + key + " must be " + type, null);
            });
        }
    }

    private WorkflowRunResult advance(
            WorkflowCheckpointEntity checkpoint,
            WorkflowGraph graph,
            Map<String, Object> inputs,
            WorkflowResumeState resume,
            WorkflowRunOptions options,
            Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink) {
        if (!store.acquireLease(checkpoint.getTenantId(), checkpoint.getRunId(), instanceId, leaseDuration)) {
            throw new PlatformException(
                    "run_lease_conflict", "Run " + checkpoint.getRunId() + " is owned by another executor", null);
        }
        CheckpointObserver observer = new CheckpointObserver(checkpoint);
        long runStartedNanos = System.nanoTime();
        metrics.runStarted();
        ScheduledFuture<?> heartbeat = LEASE_HEARTBEATS.scheduleAtFixedRate(
                () -> {
                    try {
                        if (!store.acquireLease(
                                checkpoint.getTenantId(), checkpoint.getRunId(), instanceId, leaseDuration)) {
                            metrics.leaseLost();
                            options.cancellationToken().cancel("Workflow execution lease was lost");
                        }
                    } catch (RuntimeException exception) {
                        options.cancellationToken().cancel("Workflow lease renewal failed: " + exception.getMessage());
                    }
                },
                heartbeatMillis(),
                heartbeatMillis(),
                TimeUnit.MILLISECONDS);
        try {
            if (!WorkflowRunStatus.RUNNING.name().equals(checkpoint.getStatus())) {
                checkpoint.setStatus(WorkflowRunStatus.RUNNING.name());
                store.transition(checkpoint, checkpoint.getCheckpointVersion(), WorkflowExecutionEventType.RUN_RESUMED);
            }
            java.util.Map<String, Object> telemetry = new java.util.LinkedHashMap<>(options.telemetryMetadata());
            telemetry.remove("_execution_user_id");
            telemetry.remove("_organizationDispatch");
            var metadata = JsonUtils.parseMap(checkpoint.getGraphJson());
            if (Boolean.TRUE.equals(metadata.get("_organizationDispatch"))) telemetry.put("_organizationDispatch", true);
            Object executionOwner = metadata.get("_executionUserId");
            if (executionOwner instanceof String owner) telemetry.put("_execution_user_id", owner);
            if (checkpoint.getWorkflowId() != null) telemetry.put("workflow_id", checkpoint.getWorkflowId());
            if (checkpoint.getGraphVersion() != null) telemetry.put("graph_version", checkpoint.getGraphVersion());
            var binding = streamBindings.get(checkpoint.getRunId());
            WorkflowRunResult result;
            Object savedTrace = metadata.get("_traceContext");
            var traceContext = savedTrace == null
                    ? io.aigoodle.telemetry.api.ObservationContext.current()
                    : JsonUtils.convert(savedTrace, io.aigoodle.telemetry.api.TraceContext.class);
            try (var traceScope = io.aigoodle.telemetry.api.ObservationContext.open(traceContext)) {
                java.util.function.Supplier<WorkflowRunResult> execute = () -> engine.run(
                        graph,
                        inputs,
                        checkpoint.getConversationId(),
                        stepListener != null ? stepListener : binding == null ? null : binding.steps(),
                        chatSink != null ? chatSink : binding == null ? null : binding.sink(),
                        checkpoint.getTenantId(),
                        options.withTelemetryMetadata(telemetry)
                                .withResourceTenantId((String) metadata.get("_resourceTenantId"))
                                .withAppId((String) metadata.get("_metricsAppId")),
                        resume,
                        observer);
                if (Boolean.TRUE.equals(telemetry.get("_organizationDispatch"))) {
                    CurrentUser original = organization().executionUser(checkpoint.getTenantId(), (String) executionOwner);
                    if (original == null || !checkpoint.getTenantId().equals(original.getTenantId())
                            || !original.getUserId().equals(executionOwner))
                        throw new PlatformException("organization_forbidden", "无法恢复原执行用户", null);
                    result = UserContextHolder.callAs(original, () -> {
                        var apps = applications.get();
                        if (apps != null && metadata.get("_metricsAppId") instanceof String appId) {
                            var app = apps.require(checkpoint.getTenantId(), appId);
                            if (!Boolean.TRUE.equals(app.getPublished()) || "disabled".equalsIgnoreCase(app.getStatus()))
                                throw new PlatformException("app_unavailable", "组织流程应用已停用或未发布", null);
                        }
                        return execute.get();
                    });
                } else result = execute.get();
            }
            observer.finish(result);
            if (!result.isSuccess()
                    && result.getStatus() != WorkflowRunStatus.WAITING
                    && result.getStatus() != WorkflowRunStatus.PAUSED) cleanupWait(checkpoint);
            if (runHistory != null)
                runHistory.recordStoredRun(
                        checkpoint.getTenantId(),
                        checkpoint.getWorkflowId(),
                        checkpoint.getConversationId(),
                        inputs,
                        result);
            if (!WorkflowService.automaticWait(result)) detachStream(checkpoint.getRunId());
            metrics.runFinished(result.getStatus(), System.nanoTime() - runStartedNanos);
            return result;
        } finally {
            heartbeat.cancel(false);
            store.releaseLease(checkpoint.getTenantId(), checkpoint.getRunId(), instanceId);
        }
    }

    private long heartbeatMillis() {
        return Math.max(50, leaseDuration.toMillis() / 3);
    }

    private WorkflowCheckpointEntity initialCheckpoint(
            String tenantId,
            String workflowId,
            String graphVersion,
            WorkflowGraph graph,
            Map<String, Object> inputs,
            String conversationId,
            String runId) {
        WorkflowCheckpointEntity value = new WorkflowCheckpointEntity();
        value.setTenantId(hasText(tenantId) ? tenantId : UserContextHolder.currentTenantId());
        value.setRunId(runId);
        value.setWorkflowId(workflowId);
        value.setGraphVersion(graphVersion);
        value.setGraphJson(JsonUtils.toJson(graph));
        value.setInputsJson(JsonUtils.toJson(inputs == null ? Map.of() : inputs));
        value.setConversationId(conversationId);
        value.setStatus(WorkflowRunStatus.RUNNING.name());
        Map<String, String> states = new LinkedHashMap<>();
        graph.getNodes().forEach(node -> states.put(node.getId(), NodeExecutionStatus.PENDING.name()));
        value.setNodeStatesJson(JsonUtils.toJson(states));
        value.setVariablePoolJson(JsonUtils.toJson(Map.of("sys", inputs == null ? Map.of() : inputs)));
        value.setBranchResultsJson("{}");
        value.setIterationCursorsJson("{}");
        value.setPendingNodesJson(
                JsonUtils.toJson(graph.getNodes().stream().map(NodeDef::getId).toList()));
        value.setCheckpointVersion(0L);
        return value;
    }

    private static WorkflowRunNodeEntity initialNode(String runId, NodeDef node, NodeExecutionPolicy policy) {
        WorkflowRunNodeEntity value = new WorkflowRunNodeEntity();
        value.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr());
        value.setRunId(runId);
        value.setNodeId(node.getId());
        value.setNodeType(node.getType().name());
        value.setStatus(NodeExecutionStatus.PENDING.name());
        value.setAttempt(0);
        value.setExecutionMode(policy.executionMode().name());
        value.setIdempotencyKey(policy.idempotencyKey());
        value.setResultCachePolicy(policy.resultCachePolicy().name());
        value.setResumable(policy.resumable());
        return value;
    }

    private static WorkflowResumeState resumeState(
            WorkflowCheckpointEntity checkpoint, List<WorkflowRunNodeEntity> nodes) {
        Map<String, WorkflowResumeState.ResumedNode> terminal = new LinkedHashMap<>();
        Map<String, Integer> attempts = new LinkedHashMap<>();
        for (WorkflowRunNodeEntity node : nodes) {
            attempts.put(node.getNodeId(), node.getAttempt() == null ? 0 : node.getAttempt());
            if (NodeExecutionStatus.COMPLETED.name().equals(node.getStatus())) {
                terminal.put(node.getNodeId(), new WorkflowResumeState.ResumedNode(true, node.getSelectedHandle()));
            } else if (NodeExecutionStatus.SKIPPED.name().equals(node.getStatus())) {
                terminal.put(node.getNodeId(), new WorkflowResumeState.ResumedNode(false, null));
            }
        }
        Map<String, Map<String, Object>> pool = JsonUtils.parse(
                checkpoint.getVariablePoolJson(), new TypeReference<Map<String, Map<String, Object>>>() {});
        Map<String, Object> cursors =
                JsonUtils.parse(checkpoint.getIterationCursorsJson(), new TypeReference<Map<String, Object>>() {});
        return new WorkflowResumeState(terminal, pool, attempts, cursors);
    }

    private final class CheckpointObserver implements WorkflowExecutionObserver {
        private final WorkflowCheckpointEntity checkpoint;
        private final Map<String, String> states;
        private final Map<String, String> branches;
        private final Set<String> pending;
        private final Map<String, Object> iterationCursors;
        private final Map<String, NodeDef> suspended = new LinkedHashMap<>();

        private CheckpointObserver(WorkflowCheckpointEntity checkpoint) {
            this.checkpoint = checkpoint;
            this.states = new LinkedHashMap<>(
                    JsonUtils.parse(checkpoint.getNodeStatesJson(), new TypeReference<Map<String, String>>() {}));
            this.branches = new LinkedHashMap<>(
                    JsonUtils.parse(checkpoint.getBranchResultsJson(), new TypeReference<Map<String, String>>() {}));
            this.pending = new LinkedHashSet<>(JsonUtils.parseList(checkpoint.getPendingNodesJson(), String.class));
            this.iterationCursors = new LinkedHashMap<>(
                    JsonUtils.parse(checkpoint.getIterationCursorsJson(), new TypeReference<Map<String, Object>>() {}));
        }

        @Override
        public synchronized void agentBound(String nodeId, Map<String, String> binding, ExecutionContext context) {
            checkpoint.setVariablePoolJson(JsonUtils.toJson(context.getPool().snapshot()));
            store.transition(checkpoint, checkpoint.getCheckpointVersion(), WorkflowExecutionEventType.NODE_OUTPUT);
        }

        @Override
        public synchronized void iterationProgress(String nodeId, Object cursor, ExecutionContext context) {
            iterationCursors.put(nodeId, cursor);
            checkpoint.setIterationCursorsJson(JsonUtils.toJson(iterationCursors));
            checkpoint.setVariablePoolJson(JsonUtils.toJson(context.getPool().snapshot()));
            store.transition(checkpoint, checkpoint.getCheckpointVersion(), WorkflowExecutionEventType.NODE_OUTPUT);
        }

        @Override
        public synchronized void nodeScheduled(NodeDef node, int attempt, ExecutionContext context) {
            var currentTrace = io.aigoodle.telemetry.api.ObservationContext.current();
            var graphMetadata = JsonUtils.parseMap(checkpoint.getGraphJson());
            if (currentTrace != null && !graphMetadata.containsKey("_traceContext")) {
                graphMetadata.put("_traceContext", currentTrace);
                checkpoint.setGraphJson(JsonUtils.toJson(graphMetadata));
            }
            states.put(node.getId(), NodeExecutionStatus.SCHEDULED.name());
            checkpoint.setNodeStatesJson(JsonUtils.toJson(states));
            WorkflowRunNodeEntity durableNode =
                    durableNode(node, NodeExecutionStatus.SCHEDULED, NodeResult.empty(), attempt, context);
            store.commitNode(
                    checkpoint,
                    checkpoint.getCheckpointVersion(),
                    durableNode,
                    WorkflowExecutionEventType.NODE_SCHEDULED);
        }

        @Override
        public synchronized void nodeStarted(NodeDef node, int attempt, ExecutionContext context) {
            states.put(node.getId(), NodeExecutionStatus.RUNNING.name());
            checkpoint.setNodeStatesJson(JsonUtils.toJson(states));
            WorkflowRunNodeEntity durableNode =
                    durableNode(node, NodeExecutionStatus.RUNNING, NodeResult.empty(), attempt, context);
            durableNode.setStartedAt(LocalDateTime.now());
            store.commitNode(
                    checkpoint,
                    checkpoint.getCheckpointVersion(),
                    durableNode,
                    WorkflowExecutionEventType.NODE_STARTED);
        }

        @Override
        public synchronized void nodeFinished(
                NodeDef node, NodeExecutionStatus status, NodeResult result, int attempt, ExecutionContext context) {
            states.put(node.getId(), status.name());
            if (status == NodeExecutionStatus.COMPLETED || status == NodeExecutionStatus.SKIPPED) {
                pending.remove(node.getId());
            }
            if (result.getHandle() != null) branches.put(node.getId(), result.getHandle());
            checkpoint.setNodeStatesJson(JsonUtils.toJson(states));
            checkpoint.setVariablePoolJson(JsonUtils.toJson(context.getPool().snapshot()));
            checkpoint.setBranchResultsJson(JsonUtils.toJson(branches));
            checkpoint.setPendingNodesJson(JsonUtils.toJson(new ArrayList<>(pending)));
            if (!WorkflowRunStatus.WAITING.name().equals(checkpoint.getStatus()))
                checkpoint.setResumeNodeId(pending.stream().findFirst().orElse(null));
            if (status == NodeExecutionStatus.WAITING && result.getWaitRequest() != null) {
                // Parallel branches may all suspend. Publish only the selected form after the barrier.
                suspended.put(node.getId(), node);
            }

            WorkflowRunNodeEntity durableNode = durableNode(node, status, result, attempt, context);
            durableNode.setFinishedAt(LocalDateTime.now());
            WorkflowExecutionEventType event =
                    switch (status) {
                        case FAILED -> WorkflowExecutionEventType.NODE_FAILED;
                        case RETRYING -> WorkflowExecutionEventType.NODE_RETRYING;
                        default -> WorkflowExecutionEventType.NODE_COMPLETED;
                    };
            store.commitNode(checkpoint, checkpoint.getCheckpointVersion(), durableNode, event);
            var streamingCaller = io.aigoodle.common.context.UserContextHolder.get();
            for (var output : result.getOutputs().values()) {
                if (output instanceof io.aigoodle.workflow.chat.ChatFluxHandle stream) {
                    Runnable finished = () -> {
                        Runnable persist = () -> store.completeStream(
                                checkpoint.getTenantId(), checkpoint.getRunId(), node.getId(), attempt, result);
                        if (streamingCaller == null) persist.run();
                        else io.aigoodle.common.context.UserContextHolder.runAs(streamingCaller, persist);
                    };
                    stream.observeTerminal(finished, ignored -> finished.run());
                }
            }
            metrics.nodeFinished(node.getType(), status, result);
        }

        private WorkflowRunNodeEntity durableNode(
                NodeDef node, NodeExecutionStatus status, NodeResult result, int attempt, ExecutionContext context) {
            WorkflowRunNodeEntity durableNode = new WorkflowRunNodeEntity();
            durableNode.setNodeId(node.getId());
            durableNode.setNodeType(node.getType().name());
            durableNode.setStatus(status.name());
            durableNode.setAttempt(attempt);
            durableNode.setSelectedHandle(result.getHandle());
            durableNode.setOutputsJson(JsonUtils.toJson(result.getOutputs()));
            durableNode.setError(result.getError());
            durableNode.setErrorCode(result.getErrorCode());
            durableNode.setRetryable(result.getRetryable());
            durableNode.setExecutorInstance(instanceId);
            durableNode.setTokenCount(result.getTokenCount());
            durableNode.setCost(result.getCost());
            durableNode.setExternalStatus(result.getExternalStatus());
            durableNode.setTraceId(
                    org.slf4j.MDC.get("traceId") == null
                            ? org.slf4j.MDC.get("agentTraceId")
                            : org.slf4j.MDC.get("traceId"));
            durableNode.setSpanId(
                    org.slf4j.MDC.get("spanId") == null
                            ? org.slf4j.MDC.get("agentObservationId")
                            : org.slf4j.MDC.get("spanId"));
            NodeExecutionPolicy policy = engine.executionPolicy(node, context);
            durableNode.setExecutionMode(policy.executionMode().name());
            durableNode.setIdempotencyKey(policy.idempotencyKey());
            durableNode.setResultCachePolicy(policy.resultCachePolicy().name());
            durableNode.setResumable(policy.resumable());
            return durableNode;
        }

        private synchronized void finish(WorkflowRunResult result) {
            checkpoint.setStatus(result.getStatus().name());
            checkpoint.setInterruptReason(result.getError());
            if (result.getStatus() != WorkflowRunStatus.WAITING) checkpoint.setResumeNodeId(null);
            else {
                var wait = result.getWaitRequest();
                checkpoint.setResumeNodeId(result.getWaitingNodeId());
                checkpoint.setWaitType(wait.type().name());
                checkpoint.setCorrelationKey(wait.correlationKey());
                checkpoint.setResumeTokenHash(wait.type() == NodeType.ORG_TASK ? null : sha256(wait.resumeToken()));
                checkpoint.setInputSchemaJson(JsonUtils.toJson(wait.inputSchema()));
                checkpoint.setWaitExpiresAt(local(wait.expiresAt()));
                checkpoint.setWakeAt(local(wait.wakeAt()));
                NodeDef owner = suspended.get(result.getWaitingNodeId());
                if (wait.type() == NodeType.ORG_TASK) {
                    var metadata = JsonUtils.parseMap(checkpoint.getGraphJson());
                    VariablePool pool = new VariablePool();
                    pool.restore(JsonUtils.parse(checkpoint.getVariablePoolJson(), new TypeReference<Map<String, Map<String, Object>>>() {}));
                    var task = new OrganizationTaskBridge.Request(
                            checkpoint.getTenantId(), (String) metadata.get("_executionUserId"),
                            checkpoint.getRunId(), owner.getId(), wait.correlationKey(),
                            (String) wait.inputSchema().get("workItemId"), checkpoint.getWorkflowId(),
                            (String) metadata.get("_metricsAppId"), checkpoint.getConversationId(), wait.expiresAt(),
                            OrganizationTaskContract.render(owner, pool));
                    store.organizationTransition(checkpoint, WorkflowExecutionEventType.RUN_WAITING,
                            () -> organization().create(task));
                    return;
                }
                if (humanInteractions != null && owner != null)
                    humanInteractions.ensureWaiting(checkpoint, owner, wait);
            }
            WorkflowExecutionEventType event =
                    switch (result.getStatus()) {
                        case SUCCEEDED -> WorkflowExecutionEventType.RUN_COMPLETED;
                        case WAITING -> WorkflowExecutionEventType.RUN_WAITING;
                        case PAUSED -> WorkflowExecutionEventType.RUN_PAUSED;
                        case CANCELLED -> WorkflowExecutionEventType.RUN_CANCELLED;
                        case TIMED_OUT -> WorkflowExecutionEventType.RUN_TIMED_OUT;
                        default -> WorkflowExecutionEventType.RUN_FAILED;
                    };
            store.transition(checkpoint, checkpoint.getCheckpointVersion(), event);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static LocalDateTime local(java.time.Instant value) {
        return value == null ? null : LocalDateTime.ofInstant(value, ZoneId.systemDefault());
    }

    private static String sha256(String value) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
