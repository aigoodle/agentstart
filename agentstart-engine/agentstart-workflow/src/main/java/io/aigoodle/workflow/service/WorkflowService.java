package io.aigoodle.workflow.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.agent.api.ChatArtifactTurn;
import io.aigoodle.agent.api.ChatOverrides;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.invocation.InvocationRuntime;
import io.aigoodle.agent.service.AppPublicationCheck;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.engine.OrganizationTaskContract;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.entity.WorkflowEntity;
import io.aigoodle.workflow.entity.WorkflowRunEntity;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.mapper.WorkflowMapper;
import io.aigoodle.workflow.mapper.WorkflowRunMapper;
import io.aigoodle.workflow.node.StepRecord;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for workflow definitions, draft publication and execution.
 * Runtime details and observability persistence are delegated to focused collaborators.
 */
public class WorkflowService {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ModelService invocationModels;

    @org.springframework.beans.factory.annotation.Autowired
    private ObjectProvider<AppPublicationCheck> publicationChecks;

    private void checkPublication(WorkflowEntity draft) {
        WorkflowGraph graph = graphOf(draft);
        workflowEngine.validate(graph);
        invocation(draft, graph, draft.getTenantId()).validatePublication();
        if (OrganizationTaskContract.contains(graph)) {
            if (persistentRunner == null)
                throw new PlatformException("organization_unavailable", "组织任务需要持久化工作流引擎", null);
            persistentRunner.validateOrganization(draft.getTenantId(), graph);
        }
        if (publicationChecks != null) {
            publicationChecks.orderedStream().forEach(check -> check.beforePublish(
                    draft.getTenantId(), draft.getAppId(), draft.getGraph()));
        }
    }

    private static final String DEFAULT_TENANT = "default";

    private io.aigoodle.agent.service.AppPermissionService appPermissions;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAppPermissions(io.aigoodle.agent.service.AppPermissionService appPermissions) {
        this.appPermissions = appPermissions;
    }

    private void checkApp(String tenantId, String appId, boolean write) {
        if (appPermissions != null)
            appPermissions.requireLinkedApp(defaultIfBlank(tenantId, DEFAULT_TENANT), appId, write);
    }

    private static void requireTenantAccess(String tenantId) {
        io.aigoodle.common.context.CurrentUser current = UserContextHolder.get();
        if (current != null
                && current.getTenantId() != null
                && !current.getTenantId().equals(defaultIfBlank(tenantId, DEFAULT_TENANT))) {
            throw new SecurityException("Cross-tenant workflow access is forbidden");
        }
    }

    private final WorkflowMapper workflowMapper;
    private final WorkflowEngine workflowEngine;
    private final WorkflowGraphCodec graphCodec;
    private final WorkflowRunStore runStore;
    private final PersistentWorkflowRunner persistentRunner;
    private final ObjectProvider<AppConversationService> conversationServices;

    public WorkflowService(WorkflowMapper workflowMapper, WorkflowRunMapper runMapper, WorkflowEngine workflowEngine) {
        this(workflowMapper, runMapper, workflowEngine, null);
    }

    public WorkflowService(
            WorkflowMapper workflowMapper,
            WorkflowRunMapper runMapper,
            WorkflowEngine workflowEngine,
            PersistentWorkflowRunner persistentRunner) {
        this(workflowMapper, runMapper, workflowEngine, persistentRunner, null);
    }

    public WorkflowService(
            WorkflowMapper workflowMapper,
            WorkflowRunMapper runMapper,
            WorkflowEngine workflowEngine,
            PersistentWorkflowRunner persistentRunner,
            ObjectProvider<AppConversationService> conversationServices) {
        this.workflowMapper = workflowMapper;
        this.workflowEngine = workflowEngine;
        this.graphCodec = new WorkflowGraphCodec();
        this.runStore = new WorkflowRunStore(runMapper);
        this.persistentRunner = persistentRunner;
        this.conversationServices = conversationServices;
    }

    public WorkflowEntity save(String appId, String tenantId, String name, String mode, WorkflowGraph graph) {
        return save(appId, tenantId, name, mode, graph == null ? null : graphCodec.write(graph));
    }

    /** Creates or updates the single draft row owned by an application. */
    @Transactional
    public WorkflowEntity save(String appId, String tenantId, String name, String mode, JsonNode graphDefinition) {
        return save(new WorkflowDraftDefinition(appId, tenantId, name, mode, graphDefinition));
    }

    /** Creates or updates the single draft row owned by an application. */
    @Transactional
    public WorkflowEntity save(WorkflowDraftDefinition definition) {
        requireTenantAccess(definition.tenantId());
        checkApp(definition.tenantId(), definition.applicationId(), true);
        requireAppId(definition.applicationId());
        String tenantId = defaultIfBlank(definition.tenantId(), DEFAULT_TENANT);
        WorkflowEntity draft = findDraft(tenantId, definition.applicationId());
        if (draft == null) {
            return insertDraft(definition);
        }

        WorkflowEntityFactory.updateDefinition(draft, definition.name(), definition.mode(), definition.graph());
        updateOwned(draft);
        return draft;
    }

    public WorkflowEntity require(String workflowId) {
        return require(UserContextHolder.currentTenantId(), workflowId);
    }

    public WorkflowEntity require(String tenantId, String workflowId) {
        requireTenantAccess(tenantId);
        WorkflowEntity workflow = workflowMapper.selectOne(new LambdaQueryWrapper<WorkflowEntity>()
                .eq(WorkflowEntity::getTenantId, defaultIfBlank(tenantId, DEFAULT_TENANT))
                .eq(WorkflowEntity::getId, workflowId)
                .last("LIMIT 1"));
        if (workflow == null) {
            throw new PlatformException("workflow_not_found", "Workflow not found", null);
        }
        checkApp(workflow.getTenantId(), workflow.getAppId(), false);
        return workflow;
    }

    public WorkflowGraph graphOf(WorkflowEntity workflow) {
        return graphCodec.read(workflow.getGraph());
    }

    public WorkflowGraph publishedGraphForChat(String tenantId, AppEntity app) {
        return graphOf(chatDefinition(tenantId, app, null));
    }

    private WorkflowEntity chatDefinition(String tenantId, AppEntity app, String debugId) {
        requireTenantAccess(tenantId);
        if (hasText(debugId)) {
            WorkflowEntity workflow = require(tenantId, debugId);
            if (!tenantId.equals(app.getTenantId()) || !app.getId().equals(workflow.getAppId()))
                throw new PlatformException("workflow_not_found", "调试版本不属于当前应用", null);
            return workflow;
        }
        if (!Boolean.TRUE.equals(app.getPublished()) || !hasText(app.getWorkflowId()))
            throw new PlatformException("workflow_not_found", "应用尚未发布", null);
        WorkflowEntity workflow = tenantId.equals(app.getTenantId())
                ? require(tenantId, app.getWorkflowId())
                : io.aigoodle.persistence.TenantSqlScope.bypass(
                        () -> workflowMapper.selectSharedPublished(app.getId(), app.getTenantId()));
        if (workflow == null || !Boolean.TRUE.equals(workflow.getPublished()) || !app.getId().equals(workflow.getAppId())
                || !app.getWorkflowId().equals(workflow.getId()) || "draft".equals(workflow.getVersion()))
            throw new PlatformException("workflow_not_found", "应用尚未发布可用流程", null);
        return workflow;
    }

    private InvocationRuntime invocation(WorkflowEntity workflow, WorkflowGraph graph, String resourceTenant) {
        String version = workflow.getId();
        if ("draft".equals(workflow.getVersion())) {
            version += ":" + java.util.UUID.nameUUIDFromBytes(
                    workflow.getGraph().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return new InvocationRuntime(graph, version, workflow.getTenantId(), resourceTenant, invocationModels);
    }

    public Map<String, Object> invocationConfig(String tenantId, AppEntity app, String debugId, String entry) {
        WorkflowEntity workflow = chatDefinition(tenantId, app, debugId);
        workflow.setTenantId(tenantId);
        return invocation(workflow, graphOf(workflow), app.getTenantId()).config(entry);
    }

    @FunctionalInterface
    public interface ChatExecution {
        WorkflowRunResult run(Consumer<StepRecord> listener, ChatStreamSink sink);
    }

    public record PreparedChat(String workflowId, Map<String, Object> inputs, ChatExecution execution) {}

    /** Resolve once before opening SSE. The returned execution closes over the same authorized snapshot. */
    public PreparedChat prepareChat(String tenantId, AppEntity app, String debugId,
            String conversationId, Map<String, Object> inputs) {
        return prepareChat(tenantId, app, debugId, conversationId, inputs, null);
    }

    public PreparedChat prepareChat(String tenantId, AppEntity app, String debugId,
            String conversationId, Map<String, Object> inputs, ChatOverrides overrides) {
        return prepareChat(tenantId, app, debugId, conversationId, inputs, overrides, null);
    }

    public PreparedChat prepareChat(String tenantId, AppEntity app, String debugId,
            String conversationId, Map<String, Object> inputs, ChatOverrides overrides, ChatArtifactTurn turn) {
        WorkflowEntity workflow = chatDefinition(tenantId, app, debugId);
        workflow.setTenantId(tenantId);
        String resource = app.getTenantId();
        var bound = invocation(workflow, graphOf(workflow), resource).prepare(inputs);
        WorkflowChatBinding.apply(bound.graph(), overrides, turn);
        return new PreparedChat(workflow.getId(), bound.inputs(), (listener, sink) ->
                executeBound(workflow, bound, conversationId, listener, sink, resource, null));
    }

    public List<WorkflowEntity> list(String tenantId) {
        List<WorkflowEntity> rows = workflowMapper.selectList(new LambdaQueryWrapper<WorkflowEntity>()
                .eq(WorkflowEntity::getTenantId, defaultIfBlank(tenantId, DEFAULT_TENANT))
                .orderByDesc(WorkflowEntity::getUpdatedAt));
        if (appPermissions == null) return rows;
        java.util.Set<String> denied = appPermissions.unreadableAppIds(
                defaultIfBlank(tenantId, DEFAULT_TENANT),
                rows.stream()
                        .map(WorkflowEntity::getAppId)
                        .filter(java.util.Objects::nonNull)
                        .distinct()
                        .toList());
        return rows.stream()
                .filter(row -> row.getAppId() == null || !denied.contains(row.getAppId()))
                .toList();
    }

    public WorkflowEntity update(String workflowId, String name, String mode, WorkflowGraph graph) {
        return update(workflowId, name, mode, graph == null ? null : graphCodec.write(graph));
    }

    public WorkflowEntity update(String workflowId, String name, String mode, JsonNode graphDefinition) {
        return update(UserContextHolder.currentTenantId(), workflowId, name, mode, graphDefinition);
    }

    public WorkflowEntity update(
            String tenantId, String workflowId, String name, String mode, JsonNode graphDefinition) {
        WorkflowEntity workflow = require(tenantId, workflowId);
        checkApp(workflow.getTenantId(), workflow.getAppId(), true);
        if (graphDefinition != null && Boolean.TRUE.equals(workflow.getPublished())
                && (OrganizationTaskContract.contains(graphOf(workflow))
                        || OrganizationTaskContract.contains(graphCodec.read(graphDefinition))))
            throw new PlatformException("workflow_snapshot_invalid", "请通过草稿修改组织流程后重新发布", null);
        WorkflowEntityFactory.updateDefinition(workflow, name, mode, graphDefinition);
        workflowMapper.update(
                workflow,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorkflowEntity>()
                        .eq(WorkflowEntity::getTenantId, workflow.getTenantId())
                        .eq(WorkflowEntity::getId, workflow.getId()));
        return workflow;
    }

    public void delete(String workflowId) {
        delete(UserContextHolder.currentTenantId(), workflowId);
    }

    public void delete(String tenantId, String workflowId) {
        WorkflowEntity workflow = require(tenantId, workflowId);
        checkApp(workflow.getTenantId(), workflow.getAppId(), true);
        workflowMapper.delete(new LambdaQueryWrapper<WorkflowEntity>()
                .eq(WorkflowEntity::getTenantId, defaultIfBlank(tenantId, DEFAULT_TENANT))
                .eq(WorkflowEntity::getId, workflowId));
    }

    @Transactional
    public WorkflowEntity createDraft(
            String appId, String tenantId, String mode, String name, WorkflowGraph seedGraph) {
        JsonNode initialGraph = seedGraph == null ? graphCodec.emptyGraph() : graphCodec.write(seedGraph);
        return createDraft(new WorkflowDraftDefinition(appId, tenantId, name, mode, initialGraph));
    }

    @Transactional
    public WorkflowEntity createDraft(WorkflowDraftDefinition definition) {
        checkApp(definition.tenantId(), definition.applicationId(), true);
        WorkflowEntity existingDraft =
                findDraft(defaultIfBlank(definition.tenantId(), DEFAULT_TENANT), definition.applicationId());
        if (existingDraft != null) {
            return existingDraft;
        }
        JsonNode initialGraph = definition.graph() == null ? graphCodec.emptyGraph() : definition.graph();
        return insertDraft(new WorkflowDraftDefinition(
                definition.applicationId(),
                defaultIfBlank(definition.tenantId(), DEFAULT_TENANT),
                definition.name(),
                defaultIfBlank(definition.mode(), WorkflowEntityFactory.DEFAULT_MODE),
                initialGraph));
    }

    public WorkflowEntity findDraft(String appId) {
        return findDraft(UserContextHolder.currentTenantId(), appId);
    }

    public WorkflowEntity findDraft(String tenantId, String appId) {
        checkApp(tenantId, appId, false);
        WorkflowEntity workflow = workflowMapper.selectOne(new LambdaQueryWrapper<WorkflowEntity>()
                .eq(WorkflowEntity::getTenantId, defaultIfBlank(tenantId, DEFAULT_TENANT))
                .eq(WorkflowEntity::getId, appId)
                .last("LIMIT 1"));
        return workflow != null && WorkflowEntityFactory.DRAFT_VERSION.equals(workflow.getVersion()) ? workflow : null;
    }

    @Transactional
    public WorkflowEntity saveDraft(
            String appId,
            WorkflowGraph graph,
            String features,
            String environmentVariables,
            String conversationVariables) {
        return saveDraft(
                appId,
                graph == null ? null : graphCodec.write(graph),
                features,
                environmentVariables,
                conversationVariables);
    }

    @Transactional
    public WorkflowEntity saveDraft(
            String appId,
            JsonNode graphDefinition,
            String features,
            String environmentVariables,
            String conversationVariables) {
        return saveDraft(
                appId,
                new WorkflowDraftChanges(graphDefinition, features, environmentVariables, conversationVariables));
    }

    @Transactional
    public WorkflowEntity saveDraft(String appId, WorkflowDraftChanges changes) {
        checkApp(UserContextHolder.currentTenantId(), appId, true);
        requireAppId(appId);
        String tenantId = UserContextHolder.currentTenantId();
        WorkflowEntity draft = findDraft(tenantId, appId);
        boolean isNewDraft = draft == null;
        if (isNewDraft) {
            draft = WorkflowEntityFactory.draft(
                    new WorkflowDraftDefinition(appId, tenantId, null, null, changes.graph()));
        }
        WorkflowEntityFactory.updateDesignerState(draft, changes);
        if (isNewDraft) workflowMapper.insert(draft);
        else updateOwned(draft);
        return draft;
    }

    @Transactional
    public WorkflowEntity saveDraft(String tenantId, String appId, WorkflowDraftChanges changes) {
        checkApp(tenantId, appId, true);
        requireAppId(appId);
        String scopedTenant = defaultIfBlank(tenantId, DEFAULT_TENANT);
        WorkflowEntity draft = findDraft(scopedTenant, appId);
        if (draft == null) {
            throw new PlatformException("draft_not_found", "No draft workflow for app " + appId, null);
        }
        WorkflowEntityFactory.updateDesignerState(draft, changes);
        workflowMapper.update(
                draft,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorkflowEntity>()
                        .eq(WorkflowEntity::getTenantId, scopedTenant)
                        .eq(WorkflowEntity::getId, appId));
        return draft;
    }

    /** Copies the mutable draft into a new, immutable published snapshot. */
    @Transactional
    public WorkflowEntity publishDraft(String appId, String markedName, String markedComment) {
        return publishDraft(appId, new WorkflowPublication(markedName, markedComment));
    }

    /** Copies the mutable draft into a new, immutable published snapshot. */
    @Transactional
    public WorkflowEntity publishDraft(String appId, WorkflowPublication publication) {
        checkApp(UserContextHolder.currentTenantId(), appId, true);
        WorkflowEntity draft = findDraft(appId);
        if (draft == null) {
            throw new PlatformException(
                    "draft_not_found", "No draft workflow for app " + appId + "; nothing to publish", null);
        }

        checkPublication(draft);
        WorkflowEntity snapshot = WorkflowEntityFactory.publishedSnapshot(
                draft, publication, LocalDateTime.now().toString());
        workflowMapper.insert(snapshot);
        return snapshot;
    }

    @Transactional
    public WorkflowEntity publishDraft(String tenantId, String appId, WorkflowPublication publication) {
        checkApp(tenantId, appId, true);
        WorkflowEntity draft = findDraft(tenantId, appId);
        if (draft == null) {
            throw new PlatformException("draft_not_found", "No draft workflow for app " + appId, null);
        }
        checkPublication(draft);
        WorkflowEntity snapshot = WorkflowEntityFactory.publishedSnapshot(
                draft, publication, LocalDateTime.now().toString());
        workflowMapper.insert(snapshot);
        return snapshot;
    }

    public List<WorkflowEntity> listByApp(String appId) {
        return listByApp(UserContextHolder.currentTenantId(), appId);
    }

    public List<WorkflowEntity> listByApp(String tenantId, String appId) {
        checkApp(tenantId, appId, false);
        return workflowMapper.selectList(new LambdaQueryWrapper<WorkflowEntity>()
                .eq(WorkflowEntity::getTenantId, defaultIfBlank(tenantId, DEFAULT_TENANT))
                .eq(WorkflowEntity::getAppId, appId)
                .orderByDesc(WorkflowEntity::getCreatedAt));
    }

    /** Replaces the mutable draft state with one immutable snapshot of the same app. */
    @Transactional
    public WorkflowEntity restorePublishedSnapshot(String appId, String snapshotId) {
        return restorePublishedSnapshot(UserContextHolder.currentTenantId(), appId, snapshotId);
    }

    @Transactional
    public WorkflowEntity restorePublishedSnapshot(String tenantId, String appId, String snapshotId) {
        checkApp(tenantId, appId, true);
        WorkflowEntity snapshot = require(tenantId, snapshotId);
        if (!appId.equals(snapshot.getAppId()) || !Boolean.TRUE.equals(snapshot.getPublished())) {
            throw new PlatformException(
                    "workflow_snapshot_invalid", "Workflow snapshot is not published for this application", null);
        }
        WorkflowEntity draft = findDraft(tenantId, appId);
        if (draft == null) throw new PlatformException("draft_not_found", "No draft workflow for app " + appId, null);
        WorkflowEntityFactory.updateDesignerState(
                draft,
                new WorkflowDraftChanges(
                        snapshot.getGraph(),
                        snapshot.getFeatures(),
                        snapshot.getEnvironmentVariables(),
                        snapshot.getConversationVariables()));
        workflowMapper.update(
                draft,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorkflowEntity>()
                        .eq(WorkflowEntity::getTenantId, defaultIfBlank(tenantId, DEFAULT_TENANT))
                        .eq(WorkflowEntity::getId, appId));
        return draft;
    }

    public List<WorkflowRunEntity> runs(String workflowId, int limit) {
        return runs(UserContextHolder.currentTenantId(), workflowId, limit);
    }

    public List<WorkflowRunEntity> runs(String tenantId, String workflowId, int limit) {
        require(tenantId, workflowId);
        return runStore.findRecent(defaultIfBlank(tenantId, DEFAULT_TENANT), workflowId, limit);
    }

    public List<WorkflowRunEntity> conversationRuns(String tenantId, String appId, String conversationId) {
        checkApp(tenantId, appId, false);
        List<String> definitions =
                listByApp(tenantId, appId).stream().map(WorkflowEntity::getId).toList();
        java.util.Set<String> ids = new java.util.HashSet<>(definitions);
        ids.add(appId); // app-bound ad-hoc previews use the draft id
        return runStore.findConversation(tenantId, ids, conversationId);
    }

    public WorkflowRunResult run(String workflowId, Map<String, Object> inputs, String conversationId) {
        return executeStored(workflowId, inputs, conversationId, null, null, UserContextHolder.currentTenantId());
    }

    /** Executes only when the target belongs to the authenticated trigger tenant. */
    public WorkflowRunResult runForTenant(
            String workflowId, Map<String, Object> data, String conversationId, String tenantId) {
        return executeStored(workflowId, data, conversationId, null, null, tenantId);
    }

    public WorkflowRunResult runForTenant(
            String workflowId,
            Map<String, Object> data,
            String conversationId,
            String tenantId,
            ChatStreamSink chatSink) {
        return executeStored(workflowId, data, conversationId, null, chatSink, tenantId);
    }

    public WorkflowRunResult runForTenant(
            String workflowId,
            Map<String, Object> data,
            String conversationId,
            String tenantId,
            Consumer<StepRecord> stepListener) {
        return executeStored(workflowId, data, conversationId, stepListener, null, tenantId);
    }

    public WorkflowRunResult run(
            String workflowId, Map<String, Object> inputs, String conversationId, Consumer<StepRecord> stepListener) {
        return executeStored(
                workflowId, inputs, conversationId, stepListener, null, UserContextHolder.currentTenantId());
    }

    public WorkflowRunResult run(
            String workflowId,
            Map<String, Object> inputs,
            String conversationId,
            Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink) {
        return executeStored(
                workflowId, inputs, conversationId, stepListener, chatSink, UserContextHolder.currentTenantId());
    }

    public WorkflowRunResult runGraph(WorkflowGraph graph, Map<String, Object> inputs, String conversationId) {
        return executeAdHoc(graph, inputs, conversationId, null);
    }

    public WorkflowRunResult runGraph(JsonNode graphDefinition, Map<String, Object> inputs, String conversationId) {
        return executeAdHoc(graphCodec.read(graphDefinition), inputs, conversationId, null);
    }

    public WorkflowRunResult runGraphForTenant(
            JsonNode graphDefinition, Map<String, Object> inputs, String conversationId, String tenantId) {
        return executeAdHoc(
                graphCodec.read(graphDefinition),
                inputs,
                conversationId,
                null,
                defaultIfBlank(tenantId, DEFAULT_TENANT));
    }

    public WorkflowRunResult runGraph(
            WorkflowGraph graph, Map<String, Object> inputs, String conversationId, Consumer<StepRecord> stepListener) {
        return executeAdHoc(graph, inputs, conversationId, stepListener);
    }

    public WorkflowRunResult runGraph(
            JsonNode graphDefinition,
            Map<String, Object> inputs,
            String conversationId,
            Consumer<StepRecord> stepListener) {
        return executeAdHoc(graphCodec.read(graphDefinition), inputs, conversationId, stepListener);
    }

    public WorkflowRunResult runGraphForTenant(
            JsonNode graphDefinition,
            Map<String, Object> inputs,
            String conversationId,
            String tenantId,
            Consumer<StepRecord> stepListener) {
        return executeAdHoc(
                graphCodec.read(graphDefinition),
                inputs,
                conversationId,
                stepListener,
                defaultIfBlank(tenantId, DEFAULT_TENANT));
    }

    /** App-bound ad-hoc preview; client attribution is accepted only after application access checks. */
    public WorkflowRunResult runGraphForTenant(
            JsonNode graphDefinition,
            Map<String, Object> inputs,
            String conversationId,
            String tenantId,
            String appId,
            Consumer<StepRecord> stepListener) {
        String tenant = defaultIfBlank(tenantId, DEFAULT_TENANT);
        requireTenantAccess(tenant);
        if (!hasText(appId))
            return executeAdHoc(graphCodec.read(graphDefinition), inputs, conversationId, stepListener, tenant);
        if (appPermissions == null)
            throw new PlatformException(
                    "app_access_unavailable", "Application access checks are required for attributed previews", null);
        checkApp(tenant, appId, true);
        String session =
                hasText(conversationId) ? conversationId : com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
        var preview = new InvocationRuntime(graphCodec.read(graphDefinition), "preview", tenant, tenant, invocationModels)
                .prepare(inputs);
        var graph = preview.graph();
        inputs = preview.inputs();
        var result = persistentRunner != null
                ? persistentRunner.start(
                        tenant,
                        appId,
                        null,
                        graph,
                        inputs,
                        session,
                        io.aigoodle.workflow.engine.WorkflowRunOptions.defaults(graph)
                                .withAppId(appId),
                        stepListener,
                        null)
                : workflowEngine.run(
                        graph,
                        inputs,
                        session,
                        stepListener,
                        null,
                        tenant,
                        io.aigoodle.workflow.engine.WorkflowRunOptions.defaults(graph)
                                .withAppId(appId));
        runStore.recordStoredRun(tenant, appId, session, inputs, result);
        AppConversationService conversations =
                conversationServices == null ? null : conversationServices.getIfAvailable();
        if (conversations != null) {
            try {
                conversations.recordPreview(
                        tenant,
                        appId,
                        session,
                        inputs == null ? null : text(inputs.get("query")),
                        result.answer(),
                        result.getRunId());
            } catch (RuntimeException historyFailure) {
                org.slf4j.LoggerFactory.getLogger(WorkflowService.class)
                        .error("Could not persist preview conversation {}", session, historyFailure);
            }
        }
        return result;
    }

    private WorkflowRunResult executeStored(
            String workflowId,
            Map<String, Object> inputs,
            String conversationId,
            Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink,
            String expectedTenantId) {
        WorkflowEntity workflow =
                hasText(expectedTenantId) ? require(expectedTenantId, workflowId) : require(workflowId);
        return executeDefinition(workflow, inputs, conversationId, stepListener, chatSink);
    }

    /** Reads a shared published definition, then executes entirely in the caller's tenant. */
    public WorkflowRunResult runSharedPublished(
            String appId,
            String ownerTenantId,
            Map<String, Object> inputs,
            String conversationId,
            Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink) {
        WorkflowEntity workflow = io.aigoodle.persistence.TenantSqlScope.bypass(
                () -> workflowMapper.selectSharedPublished(appId, ownerTenantId));
        if (workflow == null) throw new PlatformException("workflow_not_found", "共享应用未发布或不可访问", null);
        workflow.setTenantId(UserContextHolder.currentTenantId());
        return executeDefinition(workflow, inputs, conversationId, stepListener, chatSink, ownerTenantId);
    }

    private WorkflowRunResult executeDefinition(
            WorkflowEntity workflow,
            Map<String, Object> inputs,
            String conversationId,
            Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink) {
        return executeDefinition(workflow, inputs, conversationId, stepListener, chatSink, workflow.getTenantId());
    }

    private WorkflowRunResult executeDefinition(
            WorkflowEntity workflow,
            Map<String, Object> inputs,
            String conversationId,
            Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink,
            String resourceTenantId) {
        return executeDefinition(workflow, inputs, conversationId, stepListener, chatSink, resourceTenantId, null);
    }

    /** Only an authenticated launcher may bind its persisted, server-generated id to a published run. */
    public WorkflowRunResult launchOrganizationFlow(
            String appId, String workflowId, String runId, String description, String conversationId, String messageId) {
        var tenantId = UserContextHolder.currentTenantId();
        var workflow = require(tenantId, workflowId);
        if (persistentRunner == null || !hasText(runId) || !appId.equals(workflow.getAppId())
                || !Boolean.TRUE.equals(workflow.getPublished()) || !hasText(workflow.getVersion())
                || "draft".equalsIgnoreCase(workflow.getVersion())
                || !OrganizationTaskContract.contains(graphOf(workflow)))
            throw new PlatformException("organization_flow_invalid", "目标流程未发布或不含组织任务", null);
        return executeDefinition(workflow, Map.of("description", description, "conversationId", conversationId,
                "messageId", messageId), "org-" + runId, null, null, tenantId, runId);
    }

    private WorkflowRunResult executeDefinition(
            WorkflowEntity workflow, Map<String, Object> inputs, String conversationId, Consumer<StepRecord> stepListener,
            ChatStreamSink chatSink, String resourceTenantId, String reservedRunId) {
        var bound = invocation(workflow, graphOf(workflow), resourceTenantId).prepare(inputs);
        return executeBound(workflow, bound, conversationId, stepListener, chatSink, resourceTenantId, reservedRunId);
    }

    private WorkflowRunResult executeBound(WorkflowEntity workflow, InvocationRuntime.Bound bound,
            String conversationId, Consumer<StepRecord> stepListener, ChatStreamSink chatSink,
            String resourceTenantId, String reservedRunId) {
        String workflowId = workflow.getId();
        if (!hasText(conversationId)) conversationId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
        WorkflowGraph graph = bound.graph();
        var inputs = bound.inputs();
        if (OrganizationTaskContract.contains(graph) && hasText(workflow.getVersion())
                && !"draft".equalsIgnoreCase(workflow.getVersion())
                && (!Boolean.TRUE.equals(workflow.getPublished()) || persistentRunner == null))
            throw new PlatformException("organization_flow_invalid", "组织任务必须通过已发布的持久化流程执行", null);
        Map<String, Object> scopedInputs = new java.util.HashMap<>();
        if (inputs != null) scopedInputs.putAll(inputs);
        if (reservedRunId != null) {
            // Do not inherit private, cross-session memory for a task launched from an IM message.
            scopedInputs.put("_memory_owner_id", io.aigoodle.memory.MemoryIdentity.sessionOwner(conversationId));
        } else if (conversationId != null && !conversationId.isBlank())
            scopedInputs.put(
                    "_memory_owner_id",
                    Boolean.TRUE.equals(scopedInputs.get("_channel_conversation"))
                                    && !Boolean.TRUE.equals(scopedInputs.get("_personal_memory_verified"))
                            ? io.aigoodle.memory.MemoryIdentity.sessionOwner(conversationId)
                            : io.aigoodle.memory.MemoryIdentity.owner(conversationId));
        else scopedInputs.remove("_memory_owner_id");
        scopedInputs.put("_memory_source_app_id", workflow.getAppId() == null ? workflowId : workflow.getAppId());
        scopedInputs.put("_memory_tenant_id", workflow.getTenantId() == null ? "default" : workflow.getTenantId());
        ensureChannelConversation(workflow, scopedInputs, conversationId);
        var options = io.aigoodle.workflow.engine.WorkflowRunOptions.defaults(graph)
                .withResourceTenantId(resourceTenantId)
                .withAppId(workflow.getAppId() == null ? workflowId : workflow.getAppId())
                .withTelemetryMetadata(java.util.Map.of(
                        "workflow_id",
                        workflowId,
                        "graph_version",
                        workflow.getVersion() == null ? 0 : workflow.getVersion()));
        if (reservedRunId != null) options = options.withRunId(reservedRunId);
        WorkflowRunResult result = persistentRunner == null
                ? workflowEngine.run(
                        graph, scopedInputs, conversationId, stepListener, chatSink, workflow.getTenantId(), options)
                : persistentRunner.start(
                        workflow.getTenantId(),
                        workflowId,
                        workflow.getVersion(),
                        graph,
                        scopedInputs,
                        conversationId,
                        options,
                        stepListener,
                        chatSink);
        runStore.recordStoredRun(workflow.getTenantId(), workflowId, conversationId, scopedInputs, result);
        if (reservedRunId == null && !Boolean.TRUE.equals(scopedInputs.get("_chat_history_managed"))
                && hasText(workflow.getAppId())
                && conversationServices != null) {
            var conversations = conversationServices.getIfAvailable();
            if (conversations != null) {
                String answer = chatSink != null && !chatSink.accumulated().isEmpty()
                        ? chatSink.accumulated()
                        : result.answer();
                try {
                    conversations.recordWorkflowExchange(
                            workflow.getTenantId(),
                            workflow.getAppId(),
                            conversationId,
                            text(scopedInputs.get("query")),
                            result.answerForMemory(answer),
                            Boolean.TRUE.equals(scopedInputs.get("_channel_conversation")) ? "channel" : "workflow",
                            text(scopedInputs.get("_memory_owner_id")),
                            result.getRunId());
                } catch (RuntimeException historyFailure) {
                    org.slf4j.LoggerFactory.getLogger(WorkflowService.class)
                            .error("Could not persist workflow conversation {}", conversationId, historyFailure);
                }
            }
        }
        return result;
    }

    private void ensureChannelConversation(WorkflowEntity workflow, Map<String, Object> inputs, String conversationId) {
        if (!Boolean.parseBoolean(String.valueOf(inputs.get("_channel_conversation")))
                || conversationId == null
                || conversationId.isBlank()
                || workflow.getAppId() == null
                || conversationServices == null) return;
        AppConversationService conversations = conversationServices.getIfAvailable();
        if (conversations == null) return;
        try {
            conversations.ensure(
                    conversationId,
                    workflow.getAppId(),
                    workflow.getTenantId(),
                    text(inputs.get("query")),
                    "channel",
                    text(inputs.get("_conversation_sender_id")));
        } catch (RuntimeException exception) {
            // Conversation indexing must not prevent the workflow from running.
        }
    }

    private static String text(Object value) {
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    public static boolean automaticWait(WorkflowRunResult result) {
        return result != null
                && result.getStatus() == io.aigoodle.workflow.engine.WorkflowRunStatus.WAITING
                && result.getWaitRequest() != null
                && result.getWaitRequest().type() == io.aigoodle.workflow.graph.NodeType.SLEEP_UNTIL;
    }

    public WorkflowRunSnapshot snapshot(String tenantId, String runId) {
        requireTenantAccess(tenantId);
        if (persistentRunner == null)
            throw new PlatformException("snapshot_unavailable", "Persistent runner is required", null);
        return persistentRunner.snapshot(defaultIfBlank(tenantId, DEFAULT_TENANT), runId);
    }

    /** A parked transport virtual thread observes local state; recovery workers own execution. */
    public WorkflowRunResult followAutomatic(
            String tenantId,
            WorkflowRunResult initial,
            Consumer<WorkflowRunSnapshot> listener,
            java.util.function.BooleanSupplier disconnected) {
        if (!automaticWait(initial) && initial.getStatus() != io.aigoodle.workflow.engine.WorkflowRunStatus.RUNNING)
            return initial;
        var current = initial;
        try {
            while (!disconnected.getAsBoolean()) {
                var snapshot = snapshot(tenantId, initial.getRunId());
                listener.accept(snapshot);
                current = snapshot.result();
                if (!automaticWait(current)
                        && current.getStatus() != io.aigoodle.workflow.engine.WorkflowRunStatus.RUNNING) return current;
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return current;
                }
            }
            return current;
        } finally {
            persistentRunner.detachStream(initial.getRunId());
        }
    }

    public WorkflowRunResult resume(String tenantId, String runId) {
        if (persistentRunner == null) {
            throw new PlatformException("resume_unavailable", "Persistent workflow runner is not configured", null);
        }
        persistentRunner.checkOrganizationOperator(defaultIfBlank(tenantId, DEFAULT_TENANT), runId);
        WorkflowRunResult result = persistentRunner.resume(
                defaultIfBlank(tenantId, DEFAULT_TENANT),
                runId,
                io.aigoodle.workflow.engine.WorkflowRunOptions.defaults());
        runStore.recordStoredRun(defaultIfBlank(tenantId, DEFAULT_TENANT), null, null, Map.of(), result);
        return result;
    }

    public boolean cancel(String tenantId, String runId, String reason) {
        if (persistentRunner == null) return false;
        persistentRunner.checkOrganizationOperator(defaultIfBlank(tenantId, DEFAULT_TENANT), runId);
        return persistentRunner.cancel(defaultIfBlank(tenantId, DEFAULT_TENANT), runId, reason);
    }

    public boolean pause(String tenantId, String runId, String reason) {
        if (persistentRunner == null) return false;
        persistentRunner.checkOrganizationOperator(defaultIfBlank(tenantId, DEFAULT_TENANT), runId);
        return persistentRunner.pause(defaultIfBlank(tenantId, DEFAULT_TENANT), runId, reason);
    }

    public WorkflowSignalResult signal(
            String tenantId, String runId, String resumeToken, String eventId, Map<String, Object> payload) {
        if (persistentRunner == null) {
            throw new PlatformException("resume_unavailable", "Persistent workflow runner is not configured", null);
        }
        return persistentRunner.signal(
                defaultIfBlank(tenantId, DEFAULT_TENANT),
                runId,
                resumeToken,
                eventId,
                payload,
                io.aigoodle.workflow.engine.WorkflowRunOptions.defaults());
    }

    public WorkflowSignalResult signalByCorrelation(
            String tenantId, String correlationKey, String resumeToken, String eventId, Map<String, Object> payload) {
        if (persistentRunner == null) {
            throw new PlatformException("resume_unavailable", "Persistent workflow runner is not configured", null);
        }
        return persistentRunner.signalByCorrelation(
                defaultIfBlank(tenantId, DEFAULT_TENANT),
                correlationKey,
                resumeToken,
                eventId,
                payload,
                io.aigoodle.workflow.engine.WorkflowRunOptions.defaults());
    }

    private WorkflowRunResult executeAdHoc(
            WorkflowGraph graph, Map<String, Object> inputs, String conversationId, Consumer<StepRecord> stepListener) {
        return executeAdHoc(graph, inputs, conversationId, stepListener, UserContextHolder.currentTenantId());
    }

    private WorkflowRunResult executeAdHoc(
            WorkflowGraph graph,
            Map<String, Object> inputs,
            String conversationId,
            Consumer<StepRecord> stepListener,
            String tenantId) {
        var preview = new InvocationRuntime(graph, "preview", tenantId, tenantId, invocationModels).prepare(inputs);
        graph = preview.graph();
        inputs = preview.inputs();
        WorkflowRunResult result = persistentRunner == null
                ? workflowEngine.run(graph, inputs, conversationId, stepListener, null, tenantId)
                : persistentRunner.start(
                        tenantId,
                        null,
                        null,
                        graph,
                        inputs,
                        conversationId,
                        io.aigoodle.workflow.engine.WorkflowRunOptions.defaults(graph),
                        stepListener,
                        null);
        runStore.recordAdHocRun(tenantId, conversationId, inputs, result);
        return result;
    }

    private WorkflowEntity insertDraft(WorkflowDraftDefinition definition) {
        WorkflowEntity draft = WorkflowEntityFactory.draft(definition);
        workflowMapper.insert(draft);
        return draft;
    }

    private void updateOwned(WorkflowEntity workflow) {
        workflowMapper.update(
                workflow,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WorkflowEntity>()
                        .eq(WorkflowEntity::getTenantId, defaultIfBlank(workflow.getTenantId(), DEFAULT_TENANT))
                        .eq(WorkflowEntity::getId, workflow.getId()));
    }

    private static void requireAppId(String appId) {
        if (!hasText(appId)) {
            throw new PlatformException("app_id_required", "appId is required for every workflow draft", null);
        }
    }

    private static String defaultIfBlank(String value, String defaultValue) {
        return hasText(value) ? value : defaultValue;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
