package io.aigoodle.completion.service;

import io.aigoodle.agent.api.AgentClient;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.completion.dto.openai.OpenAIUsage;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs the published or debug Agent definition and maps the actual execution outcome. */
public class AgentChatGenerator {

    private static final Logger logger = LoggerFactory.getLogger(AgentChatGenerator.class);

    private final AgentClient executions;
    private final ChatFiles files;

    public AgentChatGenerator(AgentClient executions) {
        this(executions, null);
    }

    AgentChatGenerator(AgentClient executions, ChatFiles files) {
        this.files = files;
        this.executions = executions;
    }

    public OpenAIChatResponse generateBlocking(AppEntity application, OpenAIChatRequest request) {
        ChatFileTurn turn = open(application, request);
        AgentResponse response = prepare(application, request, turn).run(null, null);
        String text = turn == null ? response.getText() : turn.project(response.getText());
        if (turn != null && response.isCompleted()) turn.recorded(text);
        return result(request, response, OpenAIChatResponse.completion(request.getModel(), text));
    }

    private static OpenAIChatResponse result(
            OpenAIChatRequest request, AgentResponse response, OpenAIChatResponse reply) {
        reply.setConversationId(
                response.getConversationId() == null ? request.getConversationId() : response.getConversationId());
        reply.setRunId(response.getRunId());
        reply.setUsage(OpenAIUsage.from(response.getUsage()));
        reply.getChoices().getFirst().setFinishReason(AppStreamEventPayloads.finishReason(response));
        return reply;
    }

    Map<String, Object> invocationConfig(AppEntity app, boolean debug, String entry) {
        return executions.invocationConfig(app.getTenantId(), app.getId(), debug, entry);
    }

    private ChatFileTurn open(AppEntity app, OpenAIChatRequest request) {
        ensureConversationId(request);
        return files == null ? null : files.open(app.getId(), request);
    }

    private AgentClient.PreparedAgent prepare(AppEntity app, OpenAIChatRequest request, ChatFileTurn turn) {
        ensureConversationId(request);
        return executions.prepare(
                app.getTenantId(), app.getId(), null, Boolean.TRUE.equals(request.getDebug()), toAgentRequest(request, turn));
    }

    public void generateStream(AppEntity application, OpenAIChatRequest request, SseBridge.Emit emitter) {
        prepareStream(application, request).accept(emitter);
    }

    java.util.function.Consumer<SseBridge.Emit> prepareStream(AppEntity app, OpenAIChatRequest request) {
        ChatFileTurn turn = open(app, request);
        var prepared = prepare(app, request, turn);
        return emitter -> stream(app, request, prepared, emitter, turn);
    }

    private void stream(
            AppEntity application,
            OpenAIChatRequest request,
            AgentClient.PreparedAgent prepared,
            SseBridge.Emit emitter, ChatFileTurn turn) {
        String taskId = "task-" + UUID.randomUUID();
        String chunkId = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "");
        long startedAtMillis = System.currentTimeMillis();

        emitter.event(
                "chat_started",
                Map.of(
                        "task_id",
                        taskId,
                        "app_id",
                        application.getId(),
                        "conversation_id",
                        ensureConversationId(request),
                        "created_at",
                        startedAtMillis / 1000));

        emitter.event("message", OpenAIChatResponse.chunk(chunkId, request.getModel(), "assistant", null, null));
        AtomicBoolean contentWasStreamed = new AtomicBoolean(false);
        java.util.function.Consumer<String> send = token -> emitter.event("message",
                OpenAIChatResponse.chunk(chunkId, request.getModel(), null, token, null));
        var parser = turn == null ? null : turn.stream(send, emitter);
        var streamed = new StringBuilder();
        AgentResponse response;
        try {
            response = prepared.run(step -> {
                var payload = AppStreamEventPayloads.step(taskId, step);
                emitter.event("step", turn == null ? payload : turn.fields(payload));
            }, delta -> {
                if (delta == null || delta.isEmpty()) {
                    return;
                }
                contentWasStreamed.set(true);
                if (parser == null) send.accept(delta);
                else {
                    streamed.append(delta);
                    parser.push(delta);
                }
            });
        } catch (RuntimeException generationFailure) {
            logger.warn(
                    "Agent chat run failed for app {} ({}): {}",
                    application.getId(),
                    application.getName(),
                    generationFailure.getMessage());
            emitter.event("error", AppStreamEventPayloads.error(taskId, application, generationFailure));
            emitter.event("message_end", Map.of("task_id", taskId, "status", "failed"));
            return;
        }

        if (!contentWasStreamed.get()
                && (response.isCompleted() || response.getStatus() == AgentResponse.Status.MAX_ITERATIONS)
                && response.getText() != null
                && !response.getText().isEmpty()) {
            if (parser == null) send.accept(response.getText());
            else parser.push(response.getText());
        } else if (parser != null && response.isCompleted() && response.getText() != null
                && response.getText().startsWith(streamed.toString())) {
            parser.push(response.getText().substring(streamed.length()));
        } else if (parser != null && response.isCompleted() && response.getText() != null) {
            parser.push(turn.supplement(streamed.toString(), response.getText()));
        }
        if (parser != null) parser.finish();
        if (turn != null && response.isCompleted()) turn.recorded(turn.project(response.getText()));

        emitter.event(
                "message",
                result(request, response, OpenAIChatResponse.chunk(chunkId, request.getModel(), null, null, null)));
        if (response.getStatus() == AgentResponse.Status.AWAITING_APPROVAL) {
            emitter.event("agent_approval_required", AppStreamEventPayloads.approvalRequired(taskId, response));
        }
        emitter.event("chat_finished", AppStreamEventPayloads.finished(taskId, application, response, startedAtMillis));
        emitter.event(
                "message_end",
                Map.of(
                        "task_id",
                        taskId,
                        "status",
                        response.getStatus() == null
                                ? "unknown"
                                : response.getStatus().name().toLowerCase(Locale.ROOT)));
    }

    private static AgentRequest toAgentRequest(OpenAIChatRequest request, ChatFileTurn turn) {
        return AgentRequest.builder()
                .query(request.lastUserMessage())
                .conversationId(request.getConversationId())
                .timeoutMillis(request.getTimeoutMillis())
                .chatOverrides(request.getChatOverrides())
                .chatArtifactTurn(turn)
                .variables(WorkflowChatContext.chatData(request))
                .build();
    }

    private static String ensureConversationId(OpenAIChatRequest request) {
        String conversationId = request.getConversationId();
        if (conversationId == null || conversationId.isBlank()) {
            conversationId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
            request.setConversationId(conversationId);
        }
        return conversationId;
    }
}
