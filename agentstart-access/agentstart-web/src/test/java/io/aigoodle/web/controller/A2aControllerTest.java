package io.aigoodle.web.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.*;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.a2a.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class A2aControllerTest {
    @Test
    void verifiesTheExportAndBindsTheConfiguredTenantAndVersion() {
        String secret = UUID.randomUUID().toString();
        var spec = new A2aProperties.Export(
                "tenant", "help", "Help", "agent", "v7", "https://example.invalid/a2a/help", "service", secret);
        var properties = new A2aProperties(null, List.of(spec));
        var versions = mock(AgentVersionService.class);
        AgentRuntime nativeRuntime = (definition, request, steps, tokens) -> {
            assertEquals("tenant", UserContextHolder.currentTenantId());
            assertEquals("service", UserContextHolder.currentUserId());
            assertEquals("hi", request.getQuery());
            assertTrue(definition.isToolSelectionConfigured());
            assertFalse(definition.isMemoryEnabled());
            return new AgentResponse().complete("hello");
        };
        var sdk = mock(AgentRuntimeExtension.class);
        when(sdk.runtimeType()).thenReturn("AGENTSCOPE");
        when(sdk.run(any(), any(), any(), any()))
                .thenAnswer(call -> nativeRuntime.run(
                        call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)));
        var controller = new A2aController(
                new A2aClient(properties),
                properties,
                versions,
                new AgentRuntimeRegistry(mock(AgentRuntime.class), List.of(sdk)));
        assertFalse(JsonUtils.toJson(controller.card("help").getBody()).contains(secret));
        var payload = JsonUtils.readTree(
                """
            {"message":{"messageId":"a","role":"ROLE_USER","parts":[{"text":"hi"}]},"tenantId":"ignored"}
            """);
        assertEquals(
                401,
                controller
                        .send("help", "Bearer wrong", "1.0", payload)
                        .getStatusCode()
                        .value());
        verifyNoInteractions(versions);
        var agent = AgentDefinition.builder().id("agent").tenantId("tenant").build();
        when(versions.definition("tenant", "agent", "v7")).thenReturn(agent);
        when(sdk.capabilities()).thenReturn(AgentRuntimeCapabilities.NONE);
        assertEquals(
                403,
                controller
                        .send("help", "Bearer " + secret, "1.0", payload)
                        .getStatusCode()
                        .value());
        when(sdk.capabilities()).thenReturn(new AgentRuntimeCapabilities(List.of(), false, false, false, true));
        var reply = controller.send("help", "Bearer " + secret, "1.0", payload);
        assertEquals(200, reply.getStatusCode().value());
        assertEquals(
                "hello",
                JsonUtils.readTree(JsonUtils.toJson(reply.getBody()))
                        .at("/message/parts/0/text")
                        .asText());
        agent.setApprovalRequiredTools(Set.of("sensitive"));
        assertEquals(
                403,
                controller
                        .send("help", "Bearer " + secret, "1.0", payload)
                        .getStatusCode()
                        .value());
    }
}
