package io.aigoodle.server.config;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.context.*;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.support.ChatAccessMode;
import io.aigoodle.completion.support.ChatAccessPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ServerChatAccessConfigurationTest {
    private final AppService apps = mock(AppService.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(AppService.class, () -> apps)
            .withUserConfiguration(ServerChatAccessConfiguration.class, DemoChatAccessConfiguration.class)
            .withPropertyValues("spring-agent.demo.enabled=false");

    @Test
    void requiresVerifiedKeyAndPublicationAndSeparatesConsoleIdentity() {
        context.run(ctx -> {
            assertThat(ctx).hasSingleBean(ChatAccessPolicy.class);
            var policy = ctx.getBean(ChatAccessPolicy.class);
            assertThatThrownBy(() -> policy.authorizeExternal("a")).isInstanceOf(PlatformException.class);
            assertThatThrownBy(() -> policy.authorizeInternal("a")).isInstanceOf(PlatformException.class);
            var key = CurrentUser.builder()
                    .principalType(PrincipalType.APP_API_KEY)
                    .appId("a")
                    .tenantId("t")
                    .build();
            try (var scope = UserContextHolder.openScope(key)) {
                assertThatThrownBy(() -> policy.authorizeExternal("b")).isInstanceOf(PlatformException.class);
                assertThatThrownBy(() -> policy.authorizeInternal("a")).isInstanceOf(PlatformException.class);
                assertThatThrownBy(() -> policy.authorizeDebug("a", "w")).isInstanceOf(PlatformException.class);
                verifyNoInteractions(apps);
                var app = new AppEntity();
                app.setId("a");
                app.setTenantId("t");
                when(apps.require("a")).thenReturn(app);
                app.setPublished(true);
                assertThatThrownBy(() -> policy.authorizeExternal("a")).isInstanceOf(PlatformException.class);
                app.setEnableApi(true);
                var access = policy.authorizeExternal("a");
                assertThat(access.mode()).isEqualTo(ChatAccessMode.EXTERNAL_API);
                assertThat(access.userId()).isNull();
                assertThat(access.tenantId()).isEqualTo("t");
                app.setStatus("disabled");
                assertThatThrownBy(() -> policy.authorizeExternal("a")).isInstanceOf(PlatformException.class);
            }
            var user = CurrentUser.builder()
                    .principalType(PrincipalType.USER)
                    .userId("u")
                    .tenantId("t")
                    .build();
            try (var scope = UserContextHolder.openScope(user)) {
                assertThatThrownBy(() -> policy.authorizeExternal("a")).isInstanceOf(PlatformException.class);
            }
        });
    }

    @Test
    void retainsHostPolicy() {
        var custom = mock(ChatAccessPolicy.class);
        context.withBean(ChatAccessPolicy.class, () -> custom)
                .run(ctx -> assertThat(ctx.getBean(ChatAccessPolicy.class)).isSameAs(custom));
    }
}
