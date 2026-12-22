package io.aigoodle.runtime.agentscope;

import io.agentscope.core.state.InMemoryAgentStateStore;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolRegistry;
import java.util.List;
import java.util.Map;

/**
 * A single invocation with an explicit capability list, no workspace or durable SDK state.
 * Neither the host registry's execution gateway nor its persistent conversation store is used.
 */
public final class IsolatedAgentScopeRuntime {
    private IsolatedAgentScopeRuntime() {}

    public static AgentRuntime create(ModelService models, List<ToolDefinition> tools, MemoryManager history) {
        var allowed = List.copyOf(tools);
        var factory = new DefaultAgentScopeAgentFactory(
                models,
                new ToolRegistry(allowed, List.of()),
                SkillResolver.none(),
                new InMemoryAgentStateStore(),
                definition -> allowed,
                history);
        return new AgentScopeRuntime(Map.of("default", factory));
    }
}
