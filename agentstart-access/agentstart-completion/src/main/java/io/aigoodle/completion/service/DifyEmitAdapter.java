package io.aigoodle.completion.service;

import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.completion.common.SseBridge;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Translates internal OpenAI-style events into the Dify chat-messages protocol. */
final class DifyEmitAdapter implements SseBridge.Emit {

    private final SseBridge.Emit delegate;
    private final DifyEventPayloadFactory payloadFactory;
    private final boolean external = UserContextHolder.currentPrincipalType() == PrincipalType.APP_API_KEY;
    private static final Set<String> PUBLIC_FIELDS = Set.of(
            "task_id",
            "conversation_id",
            "run_id",
            "created_at",
            "status",
            "elapsed_ms",
            "total_steps",
            "iterations",
            "kind",
            "node_type",
            "failed",
            "cardId",
            "seq",
            "type",
            "stage");

    private boolean messageContentEmitted;

    DifyEmitAdapter(SseBridge.Emit delegate, String taskId, String conversationId) {
        this.delegate = delegate;
        this.payloadFactory = new DifyEventPayloadFactory(
                taskId, conversationId, UUID.randomUUID().toString());
    }

    @Override
    public boolean isCancelled() {
        return delegate.isCancelled();
    }

    @Override
    public void event(String eventName, Object eventData) {
        if (eventName == null) {
            return;
        }
        if (external && !"message".equals(eventName)) eventData = publicPayload(eventName, eventData);
        switch (eventName) {
            case "message" -> emitMessage(eventData);
            case "message_end" -> emit(payloadFactory.messageEnd(eventData, messageContentEmitted));
            case "error" -> emit(payloadFactory.error(eventData));
            case "chat_started" -> emitWrapped("workflow_started", eventData);
            case "chat_finished" -> emitWrapped("workflow_finished", eventData);
            case "step" -> emitWrapped("agent_step", eventData);
            case "workflow_started", "workflow_finished", "node_started", "node_finished" -> emitWrapped(
                    eventName, eventData);
            default -> emitWrapped(eventName, eventData);
        }
    }

    private static Map<String, Object> publicPayload(String eventName, Object data) {
        if ("error".equals(eventName)) return Map.of("message", "Application execution failed.");
        var fields = new LinkedHashMap<String, Object>();
        if (data instanceof Map<?, ?> source) {
            for (String field : PUBLIC_FIELDS) {
                Object value = source.get(field);
                if (value instanceof Number || value instanceof String || value instanceof Boolean)
                    fields.put(field, value);
            }
        }
        return fields;
    }

    private void emitMessage(Object eventData) {
        String content = OpenAIChunkContentExtractor.extract(eventData);
        if (content == null || content.isEmpty()) {
            return;
        }
        emit(payloadFactory.message(content));
        messageContentEmitted = true;
    }

    private void emitWrapped(String eventName, Object eventData) {
        emit(payloadFactory.wrapped(eventName, eventData));
    }

    private void emit(Map<String, Object> payload) {
        delegate.event("message", payload);
    }
}
