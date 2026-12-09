package io.aigoodle.runtime.agentscope;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class AgentScopeModelAutoConfiguration {
    public AgentScopeModelAutoConfiguration() {
        var registry = io.micrometer.context.ContextRegistry.getInstance();
        registry.registerThreadLocalAccessor(
                io.aigoodle.telemetry.api.ObservationContext.CONTEXT_KEY,
                io.aigoodle.telemetry.api.ObservationContext::current,
                io.aigoodle.telemetry.api.ObservationContext::setCurrent,
                () -> io.aigoodle.telemetry.api.ObservationContext.setCurrent(null));
        registry.registerThreadLocalAccessor(
                io.aigoodle.common.context.ModelExecutionScope.CONTEXT_KEY,
                io.aigoodle.common.context.ModelExecutionScope::current,
                io.aigoodle.common.context.ModelExecutionScope::setCurrent,
                () -> io.aigoodle.common.context.ModelExecutionScope.setCurrent(null));
        registry.registerThreadLocalAccessor(
                io.aigoodle.common.context.UserContextHolder.CONTEXT_KEY,
                io.aigoodle.common.context.UserContextHolder::get,
                io.aigoodle.common.context.UserContextHolder::set,
                io.aigoodle.common.context.UserContextHolder::clear);
        reactor.core.publisher.Hooks.enableAutomaticContextPropagation();
    }

    @Bean
    @ConditionalOnMissingBean(AgentScopeModels.class)
    public AgentScopeModels agentScopeModels() {
        return new AgentScopeModels();
    }
}
