package io.aigoodle.runtime.agentscope;

import io.aigoodle.agent.runtime.AgentRunStore;
import io.aigoodle.agent.runtime.InMemoryAgentRunStore;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.aigoodle.agent.config.AgentRuntimeAutoConfiguration")
@ConditionalOnBean(AgentScopeAgentFactory.class)
public class AgentScopeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(AgentScopeRuntime.class)
    public AgentScopeRuntime agentScopeRuntime(
            Map<String, AgentScopeAgentFactory> factories,
            ObjectProvider<AgentRunStore> stores,
            ObjectProvider<io.aigoodle.memory.MemoryManager> memories,
            ObjectProvider<io.aigoodle.telemetry.api.ObservationTracer> tracers) {
        var fallback = new InMemoryAgentRunStore();
        var runtime = new AgentScopeRuntime(
                factories, () -> stores.getIfAvailable(() -> fallback), memories.getIfAvailable());
        runtime.setObservationTracer(tracers.getIfAvailable());
        return runtime;
    }
}
