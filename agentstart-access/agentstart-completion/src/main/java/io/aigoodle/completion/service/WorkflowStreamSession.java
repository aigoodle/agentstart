package io.aigoodle.completion.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.completion.dto.openai.OpenAIUsage;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.engine.WorkflowRunStatus;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.node.WorkflowWaitRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Owns identifiers and SSE event formatting for one streaming workflow run. */
final class WorkflowStreamSession {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AppEntity application;
    private final OpenAIChatRequest request;
    private final WorkflowChatContext context;
    private final SseBridge.Emit emitter;
    private final String taskId = "task-" + UUID.randomUUID();
    private final String chunkId = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "");
    private final long startedAtMillis = System.currentTimeMillis();
    private final ChatStreamSink streamSink;
    private final WorkflowTaskCards taskCards;
    private final ChatFileTurn turn;
    private final ChatFileParser parser;
    private final java.util.Set<String> sentSteps = java.util.concurrent.ConcurrentHashMap.newKeySet();

    WorkflowStreamSession(
            AppEntity application, OpenAIChatRequest request, WorkflowChatContext context, SseBridge.Emit emitter) {
        this(application, request, context, emitter, null);
    }

    WorkflowStreamSession(AppEntity application, OpenAIChatRequest request, WorkflowChatContext context,
            SseBridge.Emit emitter, ChatFileTurn turn) {
        this.turn = turn;
        this.parser = turn == null ? null : turn.stream(this::emitToken, emitter);
        this.application = application;
        this.request = request;
        this.context = context;
        this.emitter = emitter;
        this.taskCards = new WorkflowTaskCards(emitter, taskId);
        this.streamSink = new ChatStreamSink(parser == null ? this::emitToken : parser::push, taskCards::accept);
    }

    void start() {
        emitter.event(
                "workflow_started",
                Map.of(
                        "task_id", taskId,
                        "workflow_id", context.workflowId(),
                        "app_id", application.getId(),
                        "conversation_id", context.conversationId(),
                        "created_at", startedAtMillis / 1000));
        emitter.event("message", OpenAIChatResponse.chunk(chunkId, request.getModel(), "assistant", null, null));
    }

    ChatStreamSink sink() {
        return streamSink;
    }

    void nodeFinished(StepRecord stepRecord) {
        if (stepRecord.isAwaitingResume()) return;
        if (!sentSteps.add(stepRecord.getNodeId() + ":" + stepRecord.getAttempt() + ":"
                + stepRecord.getIterationNodeId() + ":" + stepRecord.getIterationIndex())) return;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("task_id", taskId);
        payload.put("node_id", stepRecord.getNodeId());
        payload.put("trace_id", stepRecord.getTraceId());
        payload.put("span_id", stepRecord.getSpanId());
        payload.put("iteration_node_id", stepRecord.getIterationNodeId());
        payload.put("iteration_index", stepRecord.getIterationIndex());
        payload.put(
                "node_type",
                stepRecord.getNodeType() == null
                        ? null
                        : stepRecord.getNodeType().name());
        payload.put("title", stepRecord.getTitle());
        boolean publicInvocation = !Boolean.TRUE.equals(request.getDebug())
                && (context.inputs().containsKey("configRevision") || request.getHumanInput() != null);
        if (publicInvocation && stepRecord.getNodeType() == io.aigoodle.workflow.graph.NodeType.START) {
            // Runtime identity and private trigger data stay in the administrative trace.
            payload.put("inputs", Map.of());
            payload.put("outputs", Map.of("parameters", context.inputs().getOrDefault("parameters", Map.of())));
        } else if (stepRecord.getNodeType() == io.aigoodle.workflow.graph.NodeType.AGENT) {
            payload.put("inputs", Map.of());
            var outputs = new LinkedHashMap<String, Object>();
            if (stepRecord.getOutputs() != null)
                stepRecord.getOutputs().forEach((key, value) -> {
                    if (!key.startsWith("_") && !"steps".equals(key) && !"pendingApprovals".equals(key))
                        outputs.put(key, value);
                });
            payload.put("outputs", outputs);
        } else {
            // The resolved model locator and compiled prompt must not bypass the public form projection.
            payload.put("inputs", publicInvocation ? Map.of() : stepRecord.getInputs());
            payload.put("outputs", stepRecord.getOutputs());
        }
        payload.put("handle", stepRecord.getHandle());
        payload.put("elapsed_ms", stepRecord.getElapsedMillis());
        payload.put("failed", stepRecord.isFailed());
        payload.put("error", stepRecord.getError());
        emitter.event("node_finished", turn == null ? payload : turn.fields(payload));
    }

    void heartbeat(io.aigoodle.workflow.service.WorkflowRunSnapshot snapshot) {
        taskCards.heartbeat(snapshot);
        emitter.event("node_progress", snapshot.progress());
        var result = snapshot.result();
        if (result.getSteps() == null) return;
        boolean active =
                result.getStatus() == WorkflowRunStatus.WAITING || result.getStatus() == WorkflowRunStatus.RUNNING;
        for (var step : result.getSteps()) {
            // The scheduler temporarily cancels downstream nodes while a plugin sleeps.
            // Reporting those placeholders would finish the same END on every poll.
            if (step.getNodeId().equals(result.getWaitingNodeId()) || (active && step.isFailed())) continue;
            nodeFinished(step);
        }
    }

    static String organizationHistory(WorkflowWaitRequest wait) {
        Object id = wait.inputSchema().get("workItemId");
        if (!(id instanceof String value) || value.isBlank()) return "已创建组织任务，等待交付。";
        return "流程正在等待协作任务完成。[查看组织待办](#/organization?view=inbox&workItem="
                + java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8) + ")";
    }

    /** Emits terminal events and returns the exact answer that should be persisted. */
    String complete(WorkflowRunResult runResult) {
        return complete(runResult, ignored -> {});
    }

    String complete(WorkflowRunResult runResult, java.util.function.Consumer<String> persist) {
        taskCards.close(runResult);
        if (runResult.getStatus() == WorkflowRunStatus.WAITING && runResult.getWaitRequest() != null) {
            boolean human = java.util.Set.of(
                            io.aigoodle.workflow.graph.NodeType.HUMAN_INPUT,
                            io.aigoodle.workflow.graph.NodeType.APPROVAL)
                    .contains(runResult.getWaitRequest().type());
            Map<String, Object> reason = human ? humanInputReason(runResult) : Map.of();
            if (parser != null) parser.finish();
            String raw = human ? humanInputHistoryContent(runResult, reason) : streamSink.accumulated();
            if (runResult.getWaitRequest().type() == io.aigoodle.workflow.graph.NodeType.ORG_TASK) {
                raw = (raw.isBlank() ? "" : raw + "\n\n") + organizationHistory(runResult.getWaitRequest());
            }
            persist.accept(raw);
            if (human) emitHumanInputRequired(runResult, reason);
            if (runResult.getWaitRequest().type() == io.aigoodle.workflow.graph.NodeType.ORG_TASK) {
                emitter.event("organization_task", Map.of(
                        "workItemId", runResult.getWaitRequest().inputSchema().get("workItemId"),
                        "run_id", runResult.getRunId(),
                        "node_id", runResult.getWaitingNodeId(),
                        "status", "WAITING"));
            }
            var paused = new LinkedHashMap<String, Object>();
            paused.put("task_id", taskId);
            paused.put("run_id", runResult.getRunId());
            paused.put("waiting_node_id", runResult.getWaitingNodeId());
            paused.put("status", "waiting");
            var usage = OpenAIUsage.from(runResult.chatUsage());
            if (usage != null) paused.put("usage", usage);
            emitter.event("workflow_paused", paused);
            emitter.event("message_end", Map.of("task_id", taskId, "status", "waiting"));
            streamSink.close();
            return raw;
        }
        String workflowAnswer = WorkflowAnswerExtractor.extract(runResult, turn);
        String streamedAnswer = streamSink.accumulated();
        if (runResult.isSuccess() && !workflowAnswer.isEmpty()
                && workflowAnswer.startsWith(streamedAnswer)
                && workflowAnswer.length() > streamedAnswer.length()) {
            String tail = workflowAnswer.substring(streamedAnswer.length());
            if (parser == null) emitToken(tail);
            else parser.push(tail);
            streamedAnswer = workflowAnswer;
        } else if (turn != null && parser != null && runResult.isSuccess()) {
            String supplement = turn.supplement(streamedAnswer, workflowAnswer);
            parser.push(supplement);
            streamedAnswer += supplement;
        }
        if (parser != null) parser.finish();
        String raw = streamedAnswer.isEmpty() ? workflowAnswer : streamedAnswer;
        persist.accept(raw);
        var last = OpenAIChatResponse.chunk(
                chunkId, request.getModel(), null, null, runResult.isSuccess() ? "stop" : "error");
        last.setConversationId(context.conversationId());
        last.setRunId(runResult.getRunId());
        last.setUsage(OpenAIUsage.from(runResult.chatUsage()));
        emitter.event("message", last);
        emitter.event("workflow_finished", finishedPayload(runResult));
        emitter.event(
                "message_end", Map.of("task_id", taskId, "status", runResult.isSuccess() ? "succeeded" : "failed"));
        streamSink.close();
        return raw;
    }

    String answerForMemory(WorkflowRunResult result, String displayedAnswer) {
        if (result.getStatus() == WorkflowRunStatus.WAITING
                && result.getWaitRequest() != null
                && java.util.Set.of(
                                io.aigoodle.workflow.graph.NodeType.HUMAN_INPUT,
                                io.aigoodle.workflow.graph.NodeType.APPROVAL)
                        .contains(result.getWaitRequest().type())) {
            // Keep the pending form recoverable while filtering the preceding replies.
            String selected = result.answerForMemory(streamSink.accumulated());
            int formStart = displayedAnswer.lastIndexOf("<human-input value='");
            return formStart < 0 ? selected : selected.stripTrailing() + displayedAnswer.substring(formStart);
        }
        return result.answerForMemory(displayedAnswer);
    }

    private Map<String, Object> humanInputReason(WorkflowRunResult runResult) {
        WorkflowWaitRequest wait = runResult.getWaitRequest();
        String title = runResult.getSteps() == null
                ? null
                : runResult.getSteps().stream()
                        .filter(step -> runResult.getWaitingNodeId().equals(step.getNodeId()))
                        .map(StepRecord::getTitle)
                        .filter(value -> value != null && !value.isBlank())
                        .findFirst()
                        .orElse(null);
        Map<String, Object> reason = new LinkedHashMap<>();
        reason.put("type", wait.type().name());
        Object schemaTitle = wait.inputSchema().get("title");
        Object schemaDescription = wait.inputSchema().get("description");
        Object submitText = wait.inputSchema().get("x-submit-button-text");
        reason.put(
                "node_title",
                schemaTitle == null || String.valueOf(schemaTitle).isBlank()
                        ? (title == null ? "人工输入" : title)
                        : schemaTitle);
        if (schemaDescription != null && !String.valueOf(schemaDescription).isBlank()) {
            reason.put("prompt", schemaDescription);
        }
        if (submitText != null && !String.valueOf(submitText).isBlank()) {
            reason.put("submit_button_text", submitText);
        }
        reason.put("form_token", wait.resumeToken());
        reason.put("interaction_id", wait.inputSchema().get("x-interaction-id"));
        reason.put("access_token", wait.inputSchema().get("x-access-token"));
        reason.put("presentation_mode", wait.inputSchema().get("x-presentation-mode"));
        reason.put("run_id", runResult.getRunId());
        reason.put("input_schema", wait.inputSchema());
        if (wait.expiresAt() != null) {
            reason.put("expiration_time", wait.expiresAt().getEpochSecond());
        }
        return reason;
    }

    private void emitHumanInputRequired(WorkflowRunResult runResult, Map<String, Object> reason) {
        emitter.event(
                "human_input_required",
                Map.of(
                        "run_id", runResult.getRunId(),
                        "conversation_id", context.conversationId(),
                        "reasons", java.util.List.of(reason)));
    }

    /**
     * Persist the paused assistant turn as renderable content. This is intentionally
     * the same component contract consumed by the React chat client, so pending forms
     * survive refreshes, other browsers, and local-storage loss.
     */
    private String humanInputHistoryContent(WorkflowRunResult runResult, Map<String, Object> reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("token", reason.get("form_token"));
        payload.put("interactionId", reason.get("interaction_id"));
        payload.put("accessToken", reason.get("access_token"));
        payload.put("runId", runResult.getRunId());
        payload.put("conversationId", context.conversationId());
        payload.put("title", reason.get("node_title"));
        payload.put("prompt", reason.get("prompt"));
        payload.put("submitButtonText", reason.get("submit_button_text"));
        payload.put("expirationTime", reason.get("expiration_time"));
        payload.put("schema", reason.get("input_schema"));
        payload.values().removeIf(java.util.Objects::isNull);
        try {
            String readableJson = escapeSingleQuotedAttribute(JSON.writeValueAsString(payload));
            return streamSink.accumulated().stripTrailing() + "<human-input value='" + readableJson
                    + "'></human-input>";
        } catch (JsonProcessingException serializationFailure) {
            return streamSink.accumulated();
        }
    }

    private static String escapeSingleQuotedAttribute(String value) {
        return value.replace("&", "&amp;")
                .replace("'", "&#39;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    void fail(RuntimeException runFailure) {
        taskCards.close(null);
        streamSink.close();
        emitter.event(
                "error",
                Map.of(
                        "task_id",
                        taskId,
                        "message",
                        runFailure.getMessage() == null ? "workflow run failed" : runFailure.getMessage()));
        emitter.event("message_end", Map.of("task_id", taskId, "status", "failed"));
    }

    private void emitToken(String token) {
        emitter.event("message", OpenAIChatResponse.chunk(chunkId, request.getModel(), null, token, null));
    }

    private Map<String, Object> finishedPayload(WorkflowRunResult runResult) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("task_id", taskId);
        payload.put("run_id", runResult.getRunId());
        payload.put("workflow_id", context.workflowId());
        payload.put("conversation_id", context.conversationId());
        payload.put("trace_id", runResult.getTraceId());
        payload.put("status", runResult.isSuccess() ? "succeeded" : "failed");
        payload.put("outputs", turn == null ? runResult.getOutputs() : turn.fields(runResult.getOutputs()));
        payload.put("error", runResult.getError());
        payload.put("elapsed_ms", System.currentTimeMillis() - startedAtMillis);
        payload.put(
                "total_steps",
                runResult.getSteps() == null ? 0 : runResult.getSteps().size());
        return payload;
    }
}
