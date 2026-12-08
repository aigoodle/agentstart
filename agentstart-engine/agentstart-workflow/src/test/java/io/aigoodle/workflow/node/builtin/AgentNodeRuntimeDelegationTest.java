package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AgentNodeRuntimeDelegationTest {
    @Test
    void adaptsNodeConfigurationAndDelegatesToPublicAgentRuntime() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        AgentResponse response = new AgentResponse().complete("runtime answer");
        response.setConversationId("conversation-1");
        when(runtime.run(any(), any())).thenReturn(response);
        AgentNodeExecutor executor = new AgentNodeExecutor(runtime);
        NodeDef node = NodeDef.of("agent-node", NodeType.AGENT)
                .with("modelProvider", "openai")
                .with("modelName", "gpt-test")
                .with("systemPrompt", "Use {{#sys.topic#}} context")
                .with("query", "Answer {{#sys.query#}}")
                .with("strategy", "function_calling")
                .with("tools", java.util.List.of("calculator"));
        ExecutionContext context =
                ExecutionContext.start(Map.of("topic", "math", "query", "6*7"), "conversation-1", null);

        var result = executor.execute(node, context);

        assertThat(result.isFailed()).isFalse();
        assertThat(result.getOutputs()).containsEntry("text", "runtime answer");
        ArgumentCaptor<AgentDefinition> definition = ArgumentCaptor.forClass(AgentDefinition.class);
        ArgumentCaptor<AgentRequest> request = ArgumentCaptor.forClass(AgentRequest.class);
        verify(runtime).run(definition.capture(), request.capture());
        assertThat(definition.getValue().getStrategy()).isEqualTo(AgentStrategyType.FUNCTION_CALLING);
        assertThat(definition.getValue().getToolNames()).containsExactly("calculator");
        assertThat(definition.getValue().getInstructions()).isEqualTo("Use math context");
        assertThat(request.getValue().getQuery()).isEqualTo("Answer 6*7");
        assertThat(request.getValue().getConversationId()).isEqualTo("conversation-1");
    }

    @Test
    void preservesDesignerKnowledgeSettingsAndStructuredPrompts() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtime.run(any(), any())).thenReturn(new AgentResponse().complete("evidence answer"));
        NodeDef node = NodeDef.of("agent", NodeType.AGENT)
                .with("model", Map.of("provider", "test-provider", "modelName", "test-model"))
                .with("systemPrompt", Map.of("text", "Use evidence"))
                .with("userPrompt", Map.of("text", "Answer {{#sys.query#}}"))
                .with("agentStrategy", "AGENT_FUNCTION_CALLING")
                .with("tools", java.util.List.of(java.util.Map.of("name", "disabled-tool", "enabled", false)))
                .with("maxIterations", 12)
                .with("maxModelCalls", 16)
                .with("maxToolCalls", 18)
                .with("memoryEnabled", false)
                .with("memoryWindow", 25)
                .with("datasetIds", java.util.List.of("kb-one", "kb-two"))
                .with("ragConfig", Map.of("promptSupplement", "优先现行规定", "maxQueries", 5, "maxRounds", 2, "topK", 4));
        var result = new AgentNodeExecutor(runtime)
                .execute(node, ExecutionContext.start(Map.of("query", "报销规则"), null, null));
        assertThat(result.isFailed()).isFalse();
        ArgumentCaptor<AgentDefinition> definition = ArgumentCaptor.forClass(AgentDefinition.class);
        ArgumentCaptor<AgentRequest> request = ArgumentCaptor.forClass(AgentRequest.class);
        verify(runtime).run(definition.capture(), request.capture());
        assertThat(definition.getValue().getDatasetIds()).containsExactly("kb-one", "kb-two");
        assertThat(definition.getValue().isToolSelectionConfigured()).isTrue();
        assertThat(definition.getValue().getToolNames()).isEmpty();
        assertThat(definition.getValue().getMaxIterations()).isEqualTo(12);
        assertThat(definition.getValue().getMaxModelCalls()).isEqualTo(16);
        assertThat(definition.getValue().getMaxToolCalls()).isEqualTo(18);
        assertThat(definition.getValue().isMemoryEnabled()).isFalse();
        assertThat(definition.getValue().getMemoryWindow()).isEqualTo(25);
        assertThat(definition.getValue().getRagConfig().promptSupplement()).isEqualTo("优先现行规定");
        assertThat(definition.getValue().getRagConfig().maxQueries()).isEqualTo(5);
        assertThat(definition.getValue().getRagConfig().maxRounds()).isEqualTo(2);
        assertThat(definition.getValue().getInstructions()).isEqualTo("Use evidence");
        assertThat(definition.getValue().getStrategy()).isEqualTo(AgentStrategyType.FUNCTION_CALLING);
        assertThat(request.getValue().getQuery()).isEqualTo("Answer 报销规则");
    }
}
