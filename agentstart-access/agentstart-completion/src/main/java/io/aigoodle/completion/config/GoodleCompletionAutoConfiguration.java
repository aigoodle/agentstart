package io.aigoodle.completion.config;

import io.aigoodle.agent.service.AppApiTokenService;
import io.aigoodle.completion.support.AppAccessResolver;
import io.aigoodle.completion.support.ChatAccessPolicy;
import io.aigoodle.completion.support.DenyChatAccessPolicy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;

/**
 * Chat controllers return the same SSE publisher on either stack. WebFlux
 * writes it directly and Spring MVC adapts it through Servlet async support.
 * <p>
 * Both chat controllers check for {@code AgentClient} and {@code AppService}
 * directly. The same scan can see a provisional {@code AppGenerateService}
 * definition before its own runtime conditions have been evaluated.
 * {@code afterName} pins the order without a compile-time dependency on the
 * runtime modules (which are {@code optional} by design).
 */
@AutoConfiguration(
        afterName = {
            "io.aigoodle.model.config.GoodleModelAutoConfiguration",
            "io.aigoodle.tool.config.GoodleToolsAutoConfiguration",
            "io.aigoodle.agent.config.AgentRuntimeAutoConfiguration",
            "io.aigoodle.workflow.config.GoodleWorkflowAutoConfiguration"
        })
@ComponentScan(basePackages = {"io.aigoodle.completion.controller", "io.aigoodle.completion.service"})
public class GoodleCompletionAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AppAccessResolver appAccessResolver(ObjectProvider<AppApiTokenService> apiTokenServices) {
        return new AppAccessResolver(apiTokenServices);
    }

    @Bean
    @ConditionalOnMissingBean(ChatAccessPolicy.class)
    public ChatAccessPolicy chatAccessPolicy() {
        return new DenyChatAccessPolicy();
    }
}
