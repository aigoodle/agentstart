package io.aigoodle.workflow.node.builtin;

import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.chat.MessageRole;
import io.aigoodle.memory.*;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.List;

/** Single memory-to-prompt adapter shared by every conversational workflow LLM node. */
final class WorkflowMemoryMessages {
    private static final int MAX_TURNS = 50;

    private WorkflowMemoryMessages() {}

    static List<ChatMessage> load(MemoryManager manager, NodeDef node, ExecutionContext context) {
        if (manager == null
                || context.getConversationId() == null
                || context.getConversationId().isBlank()) return List.of();
        LlmMemoryWindow window = LlmMemoryWindow.from(node);
        if (!window.enabled()) return List.of();
        String tenant = input(context, "_memory_tenant_id", "default");
        String owner = input(context, "_memory_owner_id", MemoryIdentity.owner(context.getConversationId()));
        var messages = new java.util.ArrayList<ChatMessage>();
        if (owner == null) return List.of();
        messages.addAll(manager
                .personalContext(
                        tenant,
                        owner,
                        context.getConversationId(),
                        String.valueOf(context.getInputs().getOrDefault("query", "")),
                        Math.min(window.size(), 10))
                .stream()
                .map(item -> (ChatMessage) ModelClient.message(
                        MessageRole.SYSTEM,
                        "[Personal memory; recorded " + item.createdAt() + "; updated " + item.updatedAt() + "] "
                                + item.content()))
                .toList());
        messages.addAll(
                manager.history(tenant, owner, context.getConversationId(), Math.min(window.size(), MAX_TURNS)).stream()
                        .map(WorkflowMemoryMessages::toMessage)
                        .toList());
        return List.copyOf(messages);
    }

    private static ChatMessage toMessage(MemoryItem item) {
        String content = item.content();
        if (item.role() == MemoryRole.SYSTEM || item.role() == MemoryRole.FACT || item.role() == MemoryRole.SUMMARY)
            return ModelClient.message(MessageRole.SYSTEM, content);
        if (item.role() == MemoryRole.ASSISTANT)
            return ModelClient.message(
                    MessageRole.ASSISTANT, io.aigoodle.common.util.ArtifactMessages.modelText(content));
        if (item.role() == MemoryRole.TOOL) return ModelClient.message(MessageRole.USER, "[tool] " + content);
        return ModelClient.message(MessageRole.USER, content);
    }

    private static String input(ExecutionContext context, String key, String fallback) {
        Object value = context.getInputs().get(key);
        String text = value == null ? null : String.valueOf(value);
        return text == null || text.isBlank() ? fallback : text;
    }
}
