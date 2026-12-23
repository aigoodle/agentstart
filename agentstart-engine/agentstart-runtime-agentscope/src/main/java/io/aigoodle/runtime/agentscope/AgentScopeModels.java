package io.aigoodle.runtime.agentscope;

import io.agentscope.core.model.Model;
import io.aigoodle.model.adapter.agentscope.AgentScopeProviderModels;
import io.aigoodle.model.runtime.ModelInstance;
import java.util.Map;

/** Applies per-run settings to the same native model cached by the provider layer. */
public final class AgentScopeModels {

    public Model create(ModelInstance instance, Map<String, Object> settings) {
        return AgentScopeProviderModels.forAgent(
                instance.getAgentChatModel(), instance.getEndpoint().getProviderName(), settings);
    }
}
