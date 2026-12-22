package io.aigoodle.web.controller;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.memory.MemoryInspector;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class MemoryControllerTest {
    private final MemoryInspector inspector = mock(MemoryInspector.class);
    private final MemoryController controller = new MemoryController(inspector);
    private final MemoryController.OwnerQuery query = new MemoryController.OwnerQuery("", 1, 20);

    @Test
    void onlyTenantAdministratorsCanReadUserContent() {
        var admin = CurrentUser.builder()
                .userId("admin")
                .tenantId("tenant")
                .roles(Set.of("TENANT_ADMIN"))
                .build();
        for (var user : java.util.Arrays.asList(
                null,
                admin.toBuilder().roles(Set.of("CONNECTOR_ADMIN")).build(),
                admin.toBuilder().principalType(PrincipalType.APP_API_KEY).build())) {
            UserContextHolder.runAs(user, () -> {
                assertThatThrownBy(() -> controller.owners(query)).isInstanceOf(ResponseStatusException.class);
                assertThatThrownBy(() -> controller.search(null)).isInstanceOf(ResponseStatusException.class);
            });
        }
        verifyNoInteractions(inspector);
        UserContextHolder.runAs(admin, () -> {
            assertThat(controller.owners(query).getHeaders().getCacheControl()).contains("no-store");
            verify(inspector).owners("", 1, 20);
        });
    }
}
