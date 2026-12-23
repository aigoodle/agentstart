package io.aigoodle.runtime.agentscope;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.aigoodle.model.config.GoodleModelAutoConfiguration")
public class AgentScopeModelAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(AgentScopeModels.class)
    public AgentScopeModels agentScopeModels() {
        return new AgentScopeModels();
    }
}
