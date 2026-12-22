package io.aigoodle.completion.service;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;

/** Resolved workflow, conversation and input state for one chat request. */
record WorkflowChatContext(String workflowId, String conversationId, Map<String, Object> inputs) {

    static WorkflowChatContext resolve(AppEntity application, OpenAIChatRequest request, Logger logger) {
        String conversationId = ensureConversationId(request);
        return new WorkflowChatContext(
                resolveWorkflowId(application, request, logger), conversationId, buildInputs(request, conversationId));
    }

    private static String resolveWorkflowId(AppEntity application, OpenAIChatRequest request, Logger logger) {
        String requestedWorkflowId = request.getWorkflowId();
        if (requestedWorkflowId != null && !requestedWorkflowId.isBlank()) {
            logger.debug("Using workflow override {} for app {}", requestedWorkflowId, application.getId());
            return requestedWorkflowId;
        }
        if (Boolean.TRUE.equals(request.getDebug())) {
            logger.debug("Using draft workflow {} for app {}", application.getId(), application.getId());
            return application.getId();
        }

        String boundWorkflowId = application.getWorkflowId();
        String workflowId =
                boundWorkflowId == null || boundWorkflowId.isBlank() ? application.getId() : boundWorkflowId;
        if (workflowId == null || workflowId.isBlank()) {
            throw new PlatformException(
                    "workflow_id_missing",
                    "App " + application.getId() + " has no workflow bound; publish a workflow first.",
                    null);
        }
        return workflowId;
    }

    private static String ensureConversationId(OpenAIChatRequest request) {
        String conversationId = request.getConversationId();
        if (conversationId == null || conversationId.isBlank()) {
            conversationId = com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
            request.setConversationId(conversationId);
        }
        return conversationId;
    }

    static Map<String, Object> chatData(OpenAIChatRequest request) {
        Map<String, Object> inputs = new HashMap<>();
        if (request.getData() != null) {
            inputs.putAll(request.getData());
            // Channel/memory identity is only supplied by trusted launchers, never by chat form data.
            for (var key : java.util.List.of("_personal_memory_verified", "_channel_conversation",
                    "_conversation_sender_id", "_memory_owner_id", "_memory_tenant_id", "_memory_source_app_id",
                    "triggers", "trigger", "trigger_type", "message", "_chat_history_managed"))
                inputs.remove(key);
        }
        return inputs;
    }

    private static Map<String, Object> buildInputs(OpenAIChatRequest request, String conversationId) {
        Map<String, Object> inputs = chatData(request);
        inputs.put("_chat_history_managed", true);
        // Explicit workflow form input wins; messages provide the chat fallback.
        inputs.putIfAbsent("query", request.lastUserMessage());
        inputs.put("conversation_id", conversationId);
        return inputs;
    }
}
