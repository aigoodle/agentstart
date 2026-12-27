package io.aigoodle.completion.service;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.entity.AppMode;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;

/** Routes application chat to either the agent runtime or workflow engine. */
final class AppChatRuntimeRouter {

    private final AgentChatGenerator agentGenerator;
    private final ObjectProvider<WorkflowService> workflowServiceProvider;
    private final ObjectProvider<MemoryManager> memoryManagerProvider;

    private final ChatFiles files;
    private volatile WorkflowChatGenerator workflowGenerator;

    AppChatRuntimeRouter(
            AgentChatGenerator agentGenerator,
            ObjectProvider<WorkflowService> workflowServiceProvider,
            ObjectProvider<MemoryManager> memoryManagerProvider) {
        this(agentGenerator, workflowServiceProvider, memoryManagerProvider, null);
    }

    AppChatRuntimeRouter(
            AgentChatGenerator agentGenerator,
            ObjectProvider<WorkflowService> workflowServiceProvider,
            ObjectProvider<MemoryManager> memoryManagerProvider,
            ChatFiles files) {
        this.files = files;
        this.agentGenerator = agentGenerator;
        this.workflowServiceProvider = workflowServiceProvider;
        this.memoryManagerProvider = memoryManagerProvider;
    }

    OpenAIChatResponse generateBlocking(AppEntity application, OpenAIChatRequest request) {
        return switch (AppMode.from(application.getMode())) {
            case AGENT -> agentGenerator.generateBlocking(application, request);
            case WORKFLOW, CHATFLOW -> workflowGenerator().generateBlocking(application, request);
            case CHAT, COMPLETION -> throw unsupportedDirectMode(application);
        };
    }

    Map<String, Object> invocationConfig(String tenant, AppEntity app, String debugId, String entry) {
        if (AppMode.from(app.getMode()) == AppMode.AGENT)
            return agentGenerator.invocationConfig(app, debugId != null, entry);
        if (!isFlowApplication(app)) return Map.of("mode", "legacy");
        return workflowServiceProvider.getObject().invocationConfig(tenant, app, debugId, entry);
    }

    Consumer<SseBridge.Emit> prepareStream(AppEntity application, OpenAIChatRequest request) {
        return switch (AppMode.from(application.getMode())) {
            case AGENT -> agentGenerator.prepareStream(application, request);
            case WORKFLOW, CHATFLOW -> workflowGenerator().prepareStream(application, request);
            case CHAT, COMPLETION -> throw unsupportedDirectMode(application);
        };
    }

    static boolean isFlowApplication(AppEntity application) {
        return AppMode.from(application.getMode()).isFlow();
    }

    private static PlatformException unsupportedDirectMode(AppEntity application) {
        return new PlatformException(
                "app_mode_not_implemented",
                "Application mode '" + AppMode.from(application.getMode()).value()
                        + "' requires a direct LLM runtime and must not use the Agent runtime.",
                null);
    }

    private WorkflowChatGenerator workflowGenerator() {
        WorkflowChatGenerator existingGenerator = workflowGenerator;
        if (existingGenerator != null) {
            return existingGenerator;
        }
        synchronized (this) {
            if (workflowGenerator == null) {
                workflowGenerator = createWorkflowGenerator();
            }
            return workflowGenerator;
        }
    }

    private WorkflowChatGenerator createWorkflowGenerator() {
        WorkflowService workflowService = workflowServiceProvider.getIfAvailable();
        if (workflowService == null) {
            throw new PlatformException(
                    "workflow_unavailable", "A flow-mode app requires agentstart-workflow on the classpath.", null);
        }
        return new WorkflowChatGenerator(workflowService, memoryManagerProvider.getIfAvailable(), files);
    }
}
