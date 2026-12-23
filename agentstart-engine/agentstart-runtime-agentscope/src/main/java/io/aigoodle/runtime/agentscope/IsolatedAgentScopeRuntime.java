package io.aigoodle.runtime.agentscope;

import io.agentscope.core.state.InMemoryAgentStateStore;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.agent.runtime.IsolatedAgentRuntimeFactory;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.runtime.ModelInstanceResolver;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolRegistry;
import java.util.List;
import java.util.Map;

/**
 * A single invocation with an explicit capability list, no workspace or durable SDK state.
 * Neither the host registry's execution gateway nor its persistent conversation store is used.
 */
public final class IsolatedAgentScopeRuntime implements IsolatedAgentRuntimeFactory {
    private final ModelInstanceResolver models;
    private final String defaultRuntime;

    public IsolatedAgentScopeRuntime(ModelInstanceResolver models, String defaultRuntime) {
        this.models = models;
        this.defaultRuntime = defaultRuntime;
    }

    @Override
    public String runtimeId() {
        return "AGENTSCOPE_ISOLATED";
    }

    @Override
    public boolean supports(AgentDefinition definition) {
        String type = AgentRuntimeRegistry.resolveType(definition.getRuntimeType(), defaultRuntime);
        String ref = definition.getRuntimeRef();
        return AgentRuntimeRegistry.AGENTSCOPE.equals(type)
                && (ref == null || ref.isBlank() || "default".equals(ref) || "agentScopeAgentFactory".equals(ref));
    }

    @Override
    public AgentRuntime create(List<ToolDefinition> tools, MemoryManager history) {
        return create(models, tools, history);
    }

    public static AgentRuntime create(ModelInstanceResolver models, List<ToolDefinition> tools, MemoryManager history) {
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
