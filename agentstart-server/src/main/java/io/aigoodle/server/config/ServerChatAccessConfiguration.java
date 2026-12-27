package io.aigoodle.server.config;

import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.service.ChatAccessService;
import io.aigoodle.completion.support.*;
import io.aigoodle.workflow.service.WorkflowService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Standalone non-demo server. Embedded and custom hosts retain their own authorization policy. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "spring-agent.demo", name = "enabled", havingValue = "false")
class ServerChatAccessConfiguration {
    @Bean
    @ConditionalOnMissingBean(ChatAccessPolicy.class)
    ChatAccessPolicy serverChatAccessPolicy(AppService apps, ObjectProvider<WorkflowService> workflows) {
        var userPolicy = new UserContextChatAccessPolicy(new ChatAccessService(apps, workflows));
        return new ChatAccessPolicy() {
            @Override
            public ChatAccessContext authorizeExternal(String appId) {
                var caller = UserContextHolder.get();
                if (caller == null
                        || caller.getPrincipalType() != PrincipalType.APP_API_KEY
                        || !appId.equals(caller.getAppId()))
                    throw new PlatformException("invalid_api_key", "需要有效应用密钥", null);
                return userPolicy.authorizeExternal(appId);
            }

            @Override
            public ChatAccessContext authorizeInternal(String appId) {
                requireLogin();
                return userPolicy.authorizeInternal(appId);
            }

            @Override
            public ChatAccessContext authorizeInternalByCode(String code) {
                requireLogin();
                return userPolicy.authorizeInternalByCode(code);
            }

            @Override
            public ChatAccessContext authorizeDebug(String appId, String workflowId) {
                requireLogin();
                return userPolicy.authorizeDebug(appId, workflowId);
            }

            private void requireLogin() {
                var user = UserContextHolder.get();
                if (user == null
                        || user.getPrincipalType() != PrincipalType.USER
                        || user.getUserId() == null
                        || user.getUserId().isBlank()) throw new PlatformException("unauthorized", "需要登录用户身份", null);
            }
        };
    }
}
