package io.aigoodle.server.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.support.ChatAccessMode;
import io.aigoodle.workflow.service.WorkflowService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class DemoChatAccessConfigurationTest {
    @Test
    void resolvesAppCodeWithinVisibleTenantScope() {
        var apps = mock(AppService.class);
        var app = new AppEntity();
        app.setId("image-workflow");
        when(apps.requireVisibleByCode("text2image", "demo", "root")).thenReturn(app);
        @SuppressWarnings("unchecked")
        ObjectProvider<WorkflowService> workflows = mock(ObjectProvider.class);
        var policy = new DemoChatAccessConfiguration().demoChatAccessPolicy(apps, workflows, "demo", "user", false);
        var access = policy.authorizeInternalByCode("text2image");
        assertThat(access.appId()).isEqualTo("image-workflow");
        assertThat(access.tenantId()).isEqualTo("demo");
        assertThat(access.userId()).isEqualTo("user");
        assertThat(access.mode()).isEqualTo(ChatAccessMode.INTERNAL);
        when(apps.requireVisibleByCode("hidden", "demo", "root"))
                .thenThrow(new PlatformException("app_not_found", "应用不可见", null));
        assertThatThrownBy(() -> policy.authorizeInternalByCode("hidden"))
                .isInstanceOf(PlatformException.class).hasMessageContaining("应用不可见");
    }
}
