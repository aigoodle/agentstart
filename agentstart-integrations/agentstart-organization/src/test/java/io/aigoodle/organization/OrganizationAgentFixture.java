package io.aigoodle.organization;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.entity.AgentVersionEntity;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.agent.service.AgentService;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.channel.ChannelAgentBindingService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.memory.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

abstract class OrganizationAgentFixture {
    final AgentRuntimeRegistry runtime = mock(AgentRuntimeRegistry.class);
    final AgentService agents = mock(AgentService.class);
    final AgentVersionService versions = mock(AgentVersionService.class);
    final MemoryManager memory = mock(MemoryManager.class);
    final ChannelAgentBindingService channels = mock(ChannelAgentBindingService.class);
    final AgentDefinition published = AgentDefinition.builder()
            .id("app")
            .tenantId("t")
            .toolNames(List.of("calculator", "shell"))
            .toolSelectionConfigured(true)
            .datasetIds(List.of("sensitive"))
            .instructions("private setup")
            .modelName("mock")
            .modelProvider("mock")
            .skillIds(List.of("private"))
            .delegateAgentIds(List.of("powerful"))
            .maxToolCalls(1)
            .maxModelCalls(2)
            .maxTotalTokens(2000)
            .build();
    JdbcTemplate jdbc;
    OrganizationDirectory organization;
    OrganizationAgentService service;

    @BeforeEach
    void setup() {
        var dataSource =
                new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(
                        new ClassPathResource("db/organization-schema.sql"),
                        new ClassPathResource("db/organization-agent-schema.sql"))
                .execute(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        var properties = new OrganizationProperties(
                List.of(
                        member("t", "a", "d", "manager", "ACTIVE"), member("t", "b", "d", "buyer", "ACTIVE"),
                        member("t", "c", "d", "buyer", "ACTIVE"), member("t", "inactive", "d", "buyer", "INACTIVE"),
                        member("t", "x", "other", "buyer", "ACTIVE"), member("other", "b", "d", "buyer", "ACTIVE")),
                List.of(new OrganizationProperties.Department("t", "d", null, "department", "a")));
        var directory = new ConfiguredDirectory.Users(properties, null);
        var departments = new ConfiguredDirectory.Departments(properties);
        organization = new OrganizationDirectory(directory, departments);
        service =
                new OrganizationAgentService(jdbc, directory, departments, channels, versions, runtime, memory, agents);
        var app = new AppEntity();
        app.setId("app");
        app.setTenantId("t");
        app.setPublished(true);
        app.setMode("agent");
        app.setName("test");
        when(agents.list("t")).thenReturn(List.of(app));
        when(agents.require("t", "app")).thenReturn(app);
        var version = new AgentVersionEntity();
        version.setId("v1");
        when(versions.current("t", "app")).thenReturn(version);
        when(versions.requireRunnable("t", "app", null)).thenReturn(version);
        when(versions.requireRunnable("t", "app", "v1")).thenReturn(version);
        when(versions.definition("t", "app", "v1")).thenReturn(published);
        as("a");
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    static OrganizationProperties.Member member(
            String tenant, String id, String department, String role, String status) {
        return new OrganizationProperties.Member(tenant, id, id, department, Set.of(role), status, null);
    }

    void as(String user) {
        UserContextHolder.set(CurrentUser.builder()
                .tenantId("t")
                .userId(user)
                .principalType(PrincipalType.USER)
                .roles(Set.of("TENANT_ADMIN"))
                .build()
                .put("authorization", "private-login"));
    }

    void grant(String user) {
        as(user);
        service.update(
                "t",
                user,
                Map.of(
                        "expectedVersion",
                        0,
                        "appId",
                        "app",
                        "mode",
                        "AUTO_LIMITED",
                        "allowCalculator",
                        true,
                        "publicChat",
                        true));
    }

    AgentResponse answer(String text) {
        var response = AgentResponse.forConversation("org").complete(text);
        response.setRunId("run");
        return response;
    }
}
