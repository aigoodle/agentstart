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
    void resolvesCallerResourceParametersAndMergesFixedSelections() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtime.run(any(), any())).thenReturn(new AgentResponse().complete("ok"));
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with("skillIds", java.util.List.of("fixed-skill"))
                .with("skillIdsVariable", "{{#sys.skills#}}")
                .with("datasetIds", java.util.List.of("fixed-kb"))
                .with("datasetIdsVariable", "{{#upstream.datasets#}}");
        var context = ExecutionContext.start(Map.of("skills", "sales-report"), null, null);
        context.getPool().put("upstream", "datasets", java.util.List.of("fixed-kb", " kb-two ", "kb-two"));
        assertThat(new AgentNodeExecutor(runtime).execute(node, context).isFailed())
                .isFalse();
        var captured = ArgumentCaptor.forClass(AgentDefinition.class);
        verify(runtime).run(captured.capture(), any());
        assertThat(captured.getValue().getSkillIds()).containsExactly("fixed-skill", "sales-report");
        assertThat(captured.getValue().getDatasetIds()).containsExactly("fixed-kb", "kb-two");
    }

    @Test
    void rejectsMissingAndMalformedResourceParametersBeforeStartingAgent() {
        for (Object value : java.util.List.of(42, Map.of("id", "kb"), java.util.List.of("kb", 42))) {
            AgentRuntime runtime = mock(AgentRuntime.class);
            var node = NodeDef.of("agent", NodeType.AGENT).with("datasetIdsVariable", "{{#sys.datasets#}}");
            var context = ExecutionContext.start(Map.of("datasets", value), null, null);
            assertThat(new AgentNodeExecutor(runtime).execute(node, context).isFailed())
                    .isTrue();
            org.mockito.Mockito.verifyNoInteractions(runtime);
        }
        AgentRuntime runtime = mock(AgentRuntime.class);
        var node = NodeDef.of("agent", NodeType.AGENT).with("skillIdsVariable", "{{#sys.missing#}}");
        assertThat(new AgentNodeExecutor(runtime)
                        .execute(node, ExecutionContext.start(Map.of(), null, null))
                        .isFailed())
                .isTrue();
        org.mockito.Mockito.verifyNoInteractions(runtime);
    }

    @Test
    void currentModelPickerThinkingToggleReachesAgentEvenWithEmptyLegacySettings() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtime.run(any(), any())).thenReturn(new AgentResponse().complete("ok"));
        var params = Map.<String, Object>of("enable_thinking", false, "temperature", 0.2, "max_tokens", 2048);
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with("model", Map.of("providerName", "qwen", "modelName", "qwen3.7-plus", "completionParams", params))
                .with("modelSettings", Map.of());
        assertThat(new AgentNodeExecutor(runtime)
                        .execute(node, ExecutionContext.start(Map.of(), null, null))
                        .isFailed())
                .isFalse();
        var captured = ArgumentCaptor.forClass(AgentDefinition.class);
        verify(runtime).run(captured.capture(), any());
        assertThat(captured.getValue().getModelSettings()).containsAllEntriesOf(params);
        assertThat(io.aigoodle.model.options.ModelOptions.resolveThinkingMode(
                        captured.getValue().getModelSettings()))
                .isEqualTo("disabled");
    }

    @Test
    void explicitSettingsOverrideThinkingAliasesWhileRetainingOtherPickerSettings() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtime.run(any(), any())).thenReturn(new AgentResponse().complete("ok"));
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with(
                        "model",
                        Map.of(
                                "completion_params",
                                Map.of("thinking_mode", "enabled", "top_p", 0.8),
                                "completionParams",
                                Map.of("thinkingMode", "enabled", "temperature", 0.2)))
                .with("modelSettings", Map.of("enable_thinking", false, "max_tokens", 2048));
        assertThat(new AgentNodeExecutor(runtime)
                        .execute(node, ExecutionContext.start(Map.of(), null, null))
                        .isFailed())
                .isFalse();
        var captured = ArgumentCaptor.forClass(AgentDefinition.class);
        verify(runtime).run(captured.capture(), any());
        var settings = captured.getValue().getModelSettings();
        assertThat(settings)
                .containsEntry("enable_thinking", false)
                .containsEntry("temperature", 0.2)
                .containsEntry("top_p", 0.8)
                .containsEntry("max_tokens", 2048)
                .doesNotContainKeys("thinkingMode", "thinking_mode");
    }

    @Test
    void legacyThinkingSettingsRemainCompatible() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtime.run(any(), any())).thenReturn(new AgentResponse().complete("ok"));
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with("model", Map.of("completion_params", Map.of("enable_thinking", false)));
        new AgentNodeExecutor(runtime).execute(node, ExecutionContext.start(Map.of(), null, null));
        var captured = ArgumentCaptor.forClass(AgentDefinition.class);
        verify(runtime).run(captured.capture(), any());
        assertThat(captured.getValue().getModelSettings()).containsEntry("enable_thinking", false);
    }

    @Test
    void bindsOnlyEnabledToolPresetsAndResolvesNestedVariablesWithoutLosingTypes() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        when(runtime.run(any(), any())).thenReturn(new AgentResponse().complete("ok"));
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with(
                        "tools",
                        java.util.List.of(
                                Map.of(
                                        "name",
                                        "image",
                                        "presetParameters",
                                        Map.of(
                                                "model",
                                                Map.of("modelId", "fixed-model"),
                                                "count",
                                                "{{#sys.count#}}",
                                                "watermark",
                                                "{{#sys.watermark#}}",
                                                "references",
                                                "{{#sys.files#}}",
                                                "prompt",
                                                "Draw {{#sys.topic#}}",
                                                "nested",
                                                java.util.List.of(Map.of("value", "{{#sys.count#}}")))),
                                Map.of("name", "disabled", "enabled", false, "presetParameters", Map.of("x", 1))));
        var context = ExecutionContext.start(
                Map.of(
                        "count",
                        2,
                        "watermark",
                        false,
                        "files",
                        java.util.List.of(Map.of("url", "https://example.test/ref.png")),
                        "topic",
                        "a cat"),
                null,
                null);
        assertThat(new AgentNodeExecutor(runtime).execute(node, context).isFailed())
                .isFalse();
        var captured = ArgumentCaptor.forClass(AgentDefinition.class);
        verify(runtime).run(captured.capture(), any());
        var presets = captured.getValue().getToolParameterPresets();
        assertThat(presets).containsOnlyKeys("image");
        assertThat(presets.get("image"))
                .containsEntry("count", 2)
                .containsEntry("watermark", false)
                .containsEntry("prompt", "Draw a cat")
                .containsEntry("references", context.getPool().get("sys.files"))
                .containsEntry("nested", java.util.List.of(Map.of("value", 2)));
    }

    @Test
    void missingPresetVariablesFailBeforeStartingAnAgent() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        var node = NodeDef.of("agent", NodeType.AGENT)
                .with(
                        "tools",
                        java.util.List.of(Map.of(
                                "name",
                                "image",
                                "presetParameters",
                                Map.of("referenceImages", "{{#missing.files#}}"))));
        assertThat(new AgentNodeExecutor(runtime)
                        .execute(node, ExecutionContext.start(Map.of(), null, null))
                        .isFailed())
                .isTrue();
        org.mockito.Mockito.verifyNoInteractions(runtime);
    }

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
