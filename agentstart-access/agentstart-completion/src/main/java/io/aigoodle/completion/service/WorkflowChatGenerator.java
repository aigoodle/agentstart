package io.aigoodle.completion.service;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.engine.WorkflowRunStatus;
import io.aigoodle.workflow.service.WorkflowService;
import io.aigoodle.workflow.service.WorkflowSignalResult;
import io.aigoodle.workflow.service.WorkflowService.PreparedChat;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs workflow applications through blocking or streaming chat transports. */
public class WorkflowChatGenerator {

    private static final Logger logger = LoggerFactory.getLogger(WorkflowChatGenerator.class);

    private final WorkflowService workflowService;
    private final MemoryManager memoryManager;

    public WorkflowChatGenerator(WorkflowService workflowService, MemoryManager memoryManager) {
        this.workflowService = workflowService;
        this.memoryManager = memoryManager;
    }

    public OpenAIChatResponse generateBlocking(AppEntity application, OpenAIChatRequest request) {
        WorkflowChatContext chatContext = WorkflowChatContext.resolve(application, request, logger);
        PreparedChat prepared = prepare(application, request, chatContext);
        WorkflowRunResult runResult = prepared.execution().run(null, null);
        if (WorkflowService.automaticWait(runResult)) {
            runResult = workflowService.followAutomatic(
                    UserContextHolder.currentTenantId(), runResult, ignored -> {}, () -> Thread.currentThread()
                            .isInterrupted());
        }
        var wait = runResult.getWaitRequest();
        boolean waitingOnTask = runResult.getStatus() == WorkflowRunStatus.WAITING
                && wait != null && wait.type() == io.aigoodle.workflow.graph.NodeType.ORG_TASK;
        if (!waitingOnTask) requireSuccess(runResult);
        String answer = waitingOnTask ? WorkflowStreamSession.organizationHistory(wait) : WorkflowAnswerExtractor.extract(runResult);
        appendHistory(
                UserContextHolder.currentTenantId(),
                application.getId(),
                chatContext.conversationId(),
                request.lastUserMessage(),
                runResult.answerForMemory(answer),
                runResult.getRunId(),
                prepared.inputs());
        var response = OpenAIChatResponse.completion(request.getModel(), answer);
        response.setOutputs(waitingOnTask
                ? java.util.Map.of("status", "WAITING", "workItemId", wait.inputSchema().get("workItemId"))
                : runResult.getOutputs());
        response.setConversationId(chatContext.conversationId());
        response.setRunId(runResult.getRunId());
        return response;
    }

    public void generateStream(AppEntity application, OpenAIChatRequest request, SseBridge.Emit emitter) {
        prepareStream(application, request).accept(emitter);
    }

    Consumer<SseBridge.Emit> prepareStream(AppEntity application, OpenAIChatRequest request) {
        var context = WorkflowChatContext.resolve(application, request, logger);
        var prepared = prepare(application, request, context);
        var chatContext = new WorkflowChatContext(prepared.workflowId(), context.conversationId(), prepared.inputs());
        return emitter -> stream(application, request, emitter, chatContext, prepared);
    }

    private void stream(AppEntity application, OpenAIChatRequest request, SseBridge.Emit emitter,
            WorkflowChatContext chatContext, PreparedChat prepared) {
        WorkflowStreamSession streamSession = new WorkflowStreamSession(application, request, chatContext, emitter);
        streamSession.start();

        WorkflowRunResult runResult;
        try {
            runResult = prepared.execution().run(streamSession::nodeFinished, streamSession.sink());
            if (WorkflowService.automaticWait(runResult)) {
                runResult = workflowService.followAutomatic(
                        UserContextHolder.currentTenantId(), runResult, streamSession::heartbeat, emitter::isCancelled);
            }
            if (emitter.isCancelled()
                    && !java.util.Set.of(
                                    WorkflowRunStatus.SUCCEEDED,
                                    WorkflowRunStatus.FAILED,
                                    WorkflowRunStatus.CANCELLED,
                                    WorkflowRunStatus.TIMED_OUT)
                            .contains(runResult.getStatus())) return;
        } catch (RuntimeException runFailure) {
            logger.warn("Workflow chat run failed for app {}: {}", application.getId(), runFailure.getMessage());
            appendHistory(
                    UserContextHolder.currentTenantId(),
                    application.getId(),
                    chatContext.conversationId(),
                    request.lastUserMessage(),
                    "",
                    null,
                    prepared.inputs());
            streamSession.fail(runFailure);
            return;
        }

        String persistedAnswer = streamSession.complete(runResult);
        // WAITING is a completed chat turn too: persist the original question,
        // any direct-output text, and the renderable human-input form. Previously
        // only SUCCESS was stored, so history started at the later resume request.
        { // Failed turns retain their question and any answer already emitted as well.
            appendHistory(
                    UserContextHolder.currentTenantId(),
                    application.getId(),
                    chatContext.conversationId(),
                    request.lastUserMessage(),
                    streamSession.answerForMemory(runResult, persistedAnswer),
                    runResult.getRunId(),
                    prepared.inputs());
        }
    }

    private PreparedChat prepare(AppEntity app, OpenAIChatRequest request, WorkflowChatContext context) {
        var resume = request.getHumanInput();
        if (resume != null) {
            // A resumed turn is bound to the durable checkpoint, even after a new version was published.
            return new PreparedChat(context.workflowId(), context.inputs(), (listener, sink) ->
                    requireAccepted(workflowService.signal(UserContextHolder.currentTenantId(), resume.getRunId(),
                            resume.getResumeToken(), resume.getEventId(), resume.getPayload())).runResult());
        }
        String debugId = request.getWorkflowId();
        if ((debugId == null || debugId.isBlank()) && Boolean.TRUE.equals(request.getDebug())) debugId = app.getId();
        return workflowService.prepareChat(UserContextHolder.currentTenantId(), app, debugId,
                context.conversationId(), context.inputs());
    }

    private static WorkflowSignalResult requireAccepted(WorkflowSignalResult signal) {
        if (signal == null || !signal.accepted() || signal.runResult() == null) {
            throw new PlatformException(
                    "human_input_not_accepted",
                    signal != null && signal.duplicate()
                            ? "This human input was already submitted"
                            : "Workflow did not accept the human input",
                    null);
        }
        return signal;
    }

    private void appendHistory(
            String tenantId,
            String appId,
            String conversationId,
            String userQuery,
            String answer,
            String runId,
            java.util.Map<String, Object> variables) {
        if (memoryManager == null || conversationId == null || conversationId.isBlank()) {
            return;
        }
        answer = io.aigoodle.common.util.ArtifactMessages.chatText(answer);
        try {
            var submission = MemoryManager.submissionMetadata(variables);
            if (!submission.isEmpty()) {
                memoryManager.rememberExchangeWithMetadata(
                        tenantId,
                        io.aigoodle.memory.MemoryIdentity.owner(conversationId),
                        conversationId,
                        userQuery,
                        answer,
                        appId,
                        runId,
                        submission);
                return;
            }
            memoryManager.rememberExchange(
                    tenantId,
                    io.aigoodle.memory.MemoryIdentity.owner(conversationId),
                    conversationId,
                    userQuery,
                    answer,
                    appId,
                    runId);
        } catch (RuntimeException historyFailure) {
            logger.error(
                    "Could not persist workflow chat history for app {} conversation {}",
                    appId,
                    conversationId,
                    historyFailure);
        }
    }

    private static void requireSuccess(WorkflowRunResult runResult) {
        if (!runResult.isSuccess()) {
            throw new PlatformException(
                    "workflow_failed", runResult.getError() == null ? "Workflow failed" : runResult.getError(), null);
        }
    }
}
