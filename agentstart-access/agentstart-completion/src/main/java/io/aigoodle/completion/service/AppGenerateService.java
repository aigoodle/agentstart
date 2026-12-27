package io.aigoodle.completion.service;

import io.aigoodle.agent.api.AgentClient;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.entity.AppMode;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.completion.dto.openai.OpenAIModelList;
import io.aigoodle.completion.support.ChatAccessContext;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/** Entry point that prepares a chat request and delegates it to the application runtime. */
@Service
@ConditionalOnBean({AgentClient.class, AppService.class})
public class AppGenerateService {

    private static final Logger log = LoggerFactory.getLogger(AppGenerateService.class);

    private final AppService appService;
    private final ChatRequestInitializer requestInitializer;
    private final AppChatRuntimeRouter runtimeRouter;

    public AppGenerateService(
            AppService appService,
            AgentClient executions,
            ObjectProvider<WorkflowService> workflowServiceProvider,
            ObjectProvider<AppConversationService> conversationServiceProvider,
            ObjectProvider<MemoryManager> memoryManagerProvider) {
        this(appService, executions, workflowServiceProvider, conversationServiceProvider, memoryManagerProvider, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    AppGenerateService(
            AppService appService,
            AgentClient executions,
            ObjectProvider<WorkflowService> workflowServiceProvider,
            ObjectProvider<AppConversationService> conversationServiceProvider,
            ObjectProvider<MemoryManager> memoryManagerProvider,
            ChatFiles files) {
        this.appService = appService;
        this.requestInitializer = new ChatRequestInitializer(conversationServiceProvider, log);
        this.runtimeRouter = new AppChatRuntimeRouter(
                new AgentChatGenerator(executions, files), workflowServiceProvider, memoryManagerProvider, files);
    }

    public OpenAIChatResponse generateBlocking(String appId, OpenAIChatRequest request) {
        return generateBlocking(appId, null, request);
    }

    /** Resolve a single authorized model without enumerating other applications or provider models. */
    public OpenAIModelList.Model externalModel(ChatAccessContext access) {
        var app = chatApp(access.tenantId(), access.appId(), false);
        var mode = AppMode.from(app.getMode());
        if (!access.tenantId().equals(app.getTenantId())
                || !access.appId().equals(app.getId())
                || !Boolean.TRUE.equals(app.getEnableApi())
                || (!mode.isFlow() && !mode.isAgent())) {
            throw new PlatformException("app_api_unavailable", "Application API is not available", null);
        }
        String id = app.getAppCode() == null || app.getAppCode().isBlank() ? app.getId() : app.getAppCode();
        long created = app.getCreatedAt() == null ? 0 : app.getCreatedAt().toEpochSecond(java.time.ZoneOffset.UTC);
        return new OpenAIModelList.Model(id, "model", created, "agentstart");
    }

    public Map<String, Object> invocationConfig(ChatAccessContext access, String debugId, String entry) {
        var app = chatApp(access.tenantId(), access.appId(), debugId != null);
        return callWithUser(
                app,
                access.tenantId(),
                access.userId(),
                () -> runtimeRouter.invocationConfig(access.tenantId(), app, debugId, entry));
    }

    public OpenAIChatResponse generateBlocking(String appId, String executionTenantId, OpenAIChatRequest request) {
        return generateBlocking(appId, executionTenantId, null, request);
    }

    public OpenAIChatResponse generateBlocking(
            String appId, String executionTenantId, String executionUserId, OpenAIChatRequest request) {
        AppEntity application = prepareRequest(appId, executionTenantId, executionUserId, request);
        return callWithUser(
                application,
                executionTenantId,
                executionUserId,
                () -> runtimeRouter.generateBlocking(application, request));
    }

    public Flux<ServerSentEvent<Object>> generateStream(String appId, OpenAIChatRequest request) {
        return generateStream(appId, null, request);
    }

    public Flux<ServerSentEvent<Object>> generateStream(
            String appId, String executionTenantId, OpenAIChatRequest request) {
        return generateStream(appId, executionTenantId, null, request);
    }

    public Flux<ServerSentEvent<Object>> generateStream(
            String appId, String executionTenantId, String executionUserId, OpenAIChatRequest request) {
        AppEntity application = prepareRequest(appId, executionTenantId, executionUserId, request);
        var stream = callWithUser(
                application,
                executionTenantId,
                executionUserId,
                () -> runtimeRouter.prepareStream(application, request));
        return SseBridge.stream(emitter -> callWithUser(application, executionTenantId, executionUserId, () -> {
            stream.accept(emitter);
            return null;
        }));
    }

    public Flux<ServerSentEvent<Object>> generateDifyStream(String appId, OpenAIChatRequest request) {
        return generateDifyStream(appId, null, null, request);
    }

    public Flux<ServerSentEvent<Object>> generateDifyStream(
            String appId, String executionTenantId, String executionUserId, OpenAIChatRequest request) {
        AppEntity application = prepareRequest(appId, executionTenantId, executionUserId, request);
        String taskId = "task-" + UUID.randomUUID();
        var stream = callWithUser(
                application,
                executionTenantId,
                executionUserId,
                () -> runtimeRouter.prepareStream(application, request));
        return SseBridge.stream(emitter -> callWithUser(application, executionTenantId, executionUserId, () -> {
            stream.accept(new DifyEmitAdapter(emitter, taskId, request.getConversationId()));
            return null;
        }));
    }

    private AppEntity chatApp(String tenantId, String appId, boolean debug) {
        var app = appService.requireForChat(tenantId, appId);
        if (!debug && (!Boolean.TRUE.equals(app.getPublished()) || "disabled".equalsIgnoreCase(app.getStatus())))
            throw new PlatformException("app_unavailable", "应用尚未发布或已停用", null);
        if (!tenantId.equals(app.getTenantId()) && !AppChatRuntimeRouter.isFlowApplication(app))
            throw new PlatformException("forbidden", "独立 Agent 暂不支持跨租户调用", null);
        return app;
    }

    private AppEntity prepareRequest(
            String appId, String executionTenantId, String executionUserId, OpenAIChatRequest request) {
        String tenantId = executionTenantId == null || executionTenantId.isBlank()
                ? UserContextHolder.currentTenantId()
                : executionTenantId;
        AppEntity application = chatApp(
                tenantId,
                appId,
                Boolean.TRUE.equals(request.getDebug())
                        || request.getWorkflowId() != null
                                && !request.getWorkflowId().isBlank());
        AppEntity conversationApp = new AppEntity();
        conversationApp.setId(application.getId());
        conversationApp.setTenantId(tenantId);
        callWithUser(application, executionTenantId, executionUserId, () -> {
            requestInitializer.initialize(conversationApp, request);
            return null;
        });
        return application;
    }

    static <T> T callWithUser(AppEntity application, String executionUserId, Supplier<T> action) {
        return callWithUser(application, null, executionUserId, action);
    }

    static <T> T callWithUser(
            AppEntity application, String executionTenantId, String executionUserId, Supplier<T> action) {
        boolean tenantSpecified = executionTenantId != null && !executionTenantId.isBlank();
        CurrentUser caller = UserContextHolder.get();
        if (caller != null && caller.getPrincipalType() == PrincipalType.APP_API_KEY) {
            // The captured key identity is valid only for its own app, even when no user id was issued.
            if (!application.getId().equals(caller.getAppId())
                    || !application.getTenantId().equals(caller.getTenantId())
                    || (tenantSpecified && !executionTenantId.equals(caller.getTenantId()))
                    || (executionUserId != null && !executionUserId.equals(caller.getUserId()))) {
                throw new PlatformException("forbidden", "Application key scope mismatch", null);
            }
            return action.get();
        }
        if (!tenantSpecified && (executionUserId == null || executionUserId.isBlank())) {
            return action.get();
        }
        if (caller != null
                && (!tenantSpecified || executionTenantId.equals(caller.getTenantId()))
                && executionUserId != null
                && executionUserId.equals(caller.getUserId())) {
            return UserContextHolder.callAs(
                    caller.toBuilder().appId(application.getId()).build(), action);
        }
        CurrentUser user = CurrentUser.builder()
                .userId(executionUserId)
                .username(executionUserId)
                .tenantId(tenantSpecified ? executionTenantId : application.getTenantId())
                .appId(application.getId())
                .build();
        return UserContextHolder.callAs(user, action);
    }
}
