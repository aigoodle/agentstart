package io.aigoodle.workflow.node.builtin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.*;
import org.junit.jupiter.api.Test;

class AgentHandoffTest {
    @Test
    void singleCandidatePinsVersionAndValidatesStructuredResult() {
        var versions = mock(AgentVersionService.class);
        var target = AgentDefinition.builder()
                .id("local")
                .tenantId("tenant")
                .maxToolCalls(1)
                .build();
        when(versions.definition("tenant", "local", "v1")).thenReturn(target);
        AgentRuntime runtime = (agent, request, step, tokens) -> {
            assertEquals("local", agent.getId());
            assertTrue(agent.isToolSelectionConfigured());
            assertEquals(1, agent.getMaxToolCalls());
            assertEquals(2, agent.getMaxModelCalls());
            assertEquals("object", agent.getOutputSchema().get("type"));
            return new AgentResponse().complete(request.getQuery());
        };
        var executor = new AgentNodeExecutor(runtime, null, new AgentHandoff(runtime, () -> versions, null));
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with("agentSource", "AUTO")
                .with("candidates", List.of(Map.of("appId", "local", "versionId", "v1", "description", "answers")))
                .with("maxModelCalls", 2)
                .with("maxToolCalls", 3)
                .with("structOutputEnabled", true)
                .with(
                        "structOutput",
                        Map.of(
                                "type",
                                "object",
                                "required",
                                List.of("price"),
                                "properties",
                                Map.of("price", Map.of("type", "number"))));
        var context = ExecutionContext.start(Map.of(), null, null);
        context.setTenantId("tenant");
        var ok = executor.execute(node.with("query", "{\"price\":10}"), context);
        assertFalse(ok.isFailed(), ok.getError());
        assertEquals(Map.of("price", 10), ok.getOutputs().get("struct"));
        assertTrue(executor.execute(node.with("query", "{}"), context).isFailed());
    }

    @Test
    void invalidChoiceDoesNotCallAnyTarget() {
        var versions = mock(AgentVersionService.class);
        AgentRuntime runtime = (agent, request, step, tokens) -> new AgentResponse().complete("3");
        var executor = new AgentNodeExecutor(runtime, null, new AgentHandoff(runtime, () -> versions, null));
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with("agentSource", "AUTO")
                .with(
                        "candidates",
                        List.of(
                                Map.of("appId", "local", "versionId", "v1", "description", "one"),
                                Map.of("peerId", "remote", "description", "two")));
        var result = executor.execute(node, ExecutionContext.start(Map.of(), null, null));
        assertTrue(result.isFailed());
        assertTrue(result.getError().contains("configured candidate"));
        verifyNoInteractions(versions);
    }
}
