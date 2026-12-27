package io.aigoodle.workflow.node.builtin;

import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.chat.MessageRole;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.PromptTemplateService;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.variable.VariableResolver;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Builds the ordered message list for one LLM workflow-node invocation. */
final class LlmConversationBuilder {

    private static final Logger log = LoggerFactory.getLogger(LlmConversationBuilder.class);

    private final PromptTemplateService promptTemplateService;
    private final MemoryManager conversationMemory;

    LlmConversationBuilder(PromptTemplateService promptTemplateService, MemoryManager conversationMemory) {
        this.promptTemplateService = promptTemplateService;
        this.conversationMemory = conversationMemory;
    }

    List<ChatMessage> build(NodeDef node, ExecutionContext context) {
        List<ChatMessage> messages = new ArrayList<>();
        String systemPrompt = resolveSystemPrompt(node, context);
        String outputInstructions = LlmOutputDefinition.instructions(node);
        if (!outputInstructions.isBlank()) {
            systemPrompt = systemPrompt.isBlank() ? outputInstructions : systemPrompt + "\n\n" + outputInstructions;
        }
        if (node.getChatArtifactTurn() != null && !LlmOutputDefinition.enabled(node))
            systemPrompt = node.getChatArtifactTurn().appendInstructions(systemPrompt);
        if (!systemPrompt.isBlank()) {
            messages.add(ModelClient.message(MessageRole.SYSTEM, systemPrompt));
        }
        var overrides = node.getChatOverrides();
        if (overrides != null && !overrides.history().isEmpty()) {
            for (var item : overrides.history())
                messages.add(ModelClient.message(MessageRole.valueOf(item.role().name()), item.content()));
        } else {
            appendConversationMemory(node, context, messages);
        }

        String userTemplate = promptText(node.get("userPrompt"), node.getString("prompt", ""));
        String userPrompt = VariableResolver.render(userTemplate, context.getPool());
        messages.add(ModelClient.message(MessageRole.USER, userPrompt));
        return messages;
    }

    private String resolveSystemPrompt(NodeDef node, ExecutionContext context) {
        String templateId = node.getString("systemPromptTemplateId");
        if (templateId != null && !templateId.isBlank() && promptTemplateService != null) {
            var template = context.withResourceTenant(() -> promptTemplateService.get(
                    io.aigoodle.common.context.UserContextHolder.currentTenantId(), templateId));
            if (template != null) {
                return VariableResolver.render(template.getContent(), context.getPool(), flattenVariables(context));
            }
        }
        return VariableResolver.render(promptText(node.get("systemPrompt"), ""), context.getPool());
    }

    private static String promptText(Object configured, String fallback) {
        if (configured instanceof Map<?, ?> prompt) {
            return prompt.get("text") instanceof String text ? text : fallback;
        }
        return configured == null ? fallback : String.valueOf(configured);
    }

    private static Map<String, Object> flattenVariables(ExecutionContext context) {
        Map<String, Object> flattenedVariables = new HashMap<>();
        Map<String, Map<String, Object>> variablesByNamespace =
                context.getPool().snapshot();
        Map<String, Object> systemVariables = variablesByNamespace.get("sys");
        if (systemVariables != null) {
            flattenedVariables.putAll(systemVariables);
        }
        for (Map.Entry<String, Map<String, Object>> namespace : variablesByNamespace.entrySet()) {
            if (!"sys".equals(namespace.getKey())) {
                flattenedVariables.putAll(namespace.getValue());
            }
        }
        return flattenedVariables;
    }

    private void appendConversationMemory(NodeDef node, ExecutionContext context, List<ChatMessage> messages) {
        try {
            messages.addAll(WorkflowMemoryMessages.load(conversationMemory, node, context));
        } catch (Exception exception) {
            log.warn(
                    "Memory load skipped for node {} / conversation {}: {}",
                    node.getId(),
                    context.getConversationId(),
                    exception.getMessage());
        }
    }
}
