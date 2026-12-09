package io.aigoodle.agent.strategy;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.ai.chat.ChatOptions;
import io.aigoodle.model.options.ModelOptions;

/** Per-application generation settings expressed solely in AgentScope types. */
public final class AgentChatOptionsFactory {
    private AgentChatOptionsFactory() {}

    public static ChatOptions build(AgentDefinition definition) {
        if (definition == null
                || definition.getModelSettings() == null
                || definition.getModelSettings().isEmpty()) return null;
        return ModelOptions.build(definition.getModelProvider(), definition.getModelSettings());
    }

    public static String resolveThinkingMode(AgentDefinition definition) {
        return definition == null ? null : ModelOptions.resolveThinkingMode(definition.getModelSettings());
    }
}
