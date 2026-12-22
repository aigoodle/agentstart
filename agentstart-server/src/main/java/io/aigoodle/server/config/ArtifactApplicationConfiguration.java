package io.aigoodle.server.config;

import io.aigoodle.agent.service.AppService;
import io.aigoodle.artifact.ArtifactApplicationResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ArtifactApplicationConfiguration {
    @Bean
    ArtifactApplicationResolver artifactApplicationResolver(ObjectProvider<AppService> apps) {
        return (tenantId, appId) ->
                apps.getObject().requireForChat(tenantId, appId).getAppCode();
    }
}
