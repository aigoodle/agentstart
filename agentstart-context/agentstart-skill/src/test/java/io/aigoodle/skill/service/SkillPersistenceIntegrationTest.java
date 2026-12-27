package io.aigoodle.skill.service;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        classes = SkillPersistenceIntegrationTest.TestApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:skillmigration;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:db/skill-schema.sql"
        })
class SkillPersistenceIntegrationTest {
    @Autowired
    private SkillService service;

    @Test
    void lifecycleAndTenantIsolationWorkWithRealPersistence() {
        var principal =
                CurrentUser.builder().tenantId("skill-a").userId("publisher").build();
        UserContextHolder.runAs(principal, () -> {
            var request = new SaveSkillRequest();
            request.setCode("sales-report");
            request.setName("Sales report");
            request.setInstructions("Summarize sales");
            request.setToolNames(List.of("query_sales"));
            var created = service.create("skill-a", request);
            assertEquals("DRAFT", created.getStatus());
            assertThrows(RuntimeException.class, () -> service.resolve("skill-a", List.of(created.getId())));
            service.setStatus("skill-a", created.getId(), "PUBLISHED");
            assertEquals(
                    List.of("query_sales"),
                    service.resolve("skill-a", List.of(created.getId())).toolNames());
            assertEquals(
                    service.resolve("skill-a", List.of(created.getId())).prompt(),
                    service.resolve("skill-a", List.of("sales-report", created.getId()))
                            .prompt());
            assertThrows(RuntimeException.class, () -> service.resolve("skill-b", List.of("sales-report")));
            request.setName("Updated report");
            service.update("skill-a", created.getId(), request);
            assertEquals(
                    "Updated report",
                    service.require("skill-a", created.getId()).getName());
            assertThrows(SecurityException.class, () -> service.list("skill-b", null));
            assertThrows(SecurityException.class, () -> service.create("skill-b", request));
            assertThrows(SecurityException.class, () -> service.delete("skill-b", created.getId()));
            service.delete("skill-a", created.getId());
            assertTrue(service.list("skill-a", null).isEmpty());
        });
    }

    @Test
    void reviewAndExecutionAreBoundToTheApprovedVersion() {
        var principal = CurrentUser.builder()
                .tenantId("tools")
                .userId("admin")
                .roles(java.util.Set.of("SKILL_ADMIN"))
                .build();
        var bytes = SkillArchiveTest.zip("report/scripts/main.py", "print(input())");
        assertThrows(RuntimeException.class, () -> service.upload("tools", null, null, "a.zip", bytes));
        UserContextHolder.runAs(principal, () -> {
            var created = service.upload("tools", null, null, "a.zip", bytes);
            String id = created.getId();
            assertNull(service.require("tools", id).getScript());
            assertEquals("print(input())", service.review("tools", id).script());
            assertThrows(SecurityException.class, () -> service.review("other", id));
            assertThrows(RuntimeException.class, () -> service.update("tools", id, new SaveSkillRequest()));
            assertThrows(RuntimeException.class, () -> service.execute("tools", id, 1L, ""));
            assertThrows(RuntimeException.class, () -> service.setStatus("tools", id, "PUBLISHED", 0L));
            service.setStatus("tools", id, "PUBLISHED", 1L);
            assertFalse(service.resolve("tools", List.of(id)).prompt().contains("print(input())"));
            assertThrows(RuntimeException.class, () -> service.execute("tools", id, 1L, ""));
            assertEquals("ok", service.execute("tools", id, 2L, "ok").stdout());
            service.upload("tools", id, 2L, "b.zip", SkillArchiveTest.zip(null, null));
            assertNull(service.review("tools", id).script());
            assertEquals("DRAFT", service.require("tools", id).getStatus());
            service.delete("tools", id);
        });
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
        @org.springframework.context.annotation.Bean
        SkillSandbox sandbox() {
            return (script, stdin) -> new SkillSandbox.Result(stdin, "", true);
        }
    }
}
