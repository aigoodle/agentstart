package io.aigoodle.workflow.invocation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.agent.runtime.AgentRuntimeExtension;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.enums.ModelFeature;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AgentInvocationBindingTest {
    private static final String FORM =
            """
        {"variables":[
          {"name":"topic","type":"string","ui":{"exposed":true,"control":"text"}},
          {"name":"count","type":"number","defaultValue":0,"ui":{"exposed":true,"control":"number"}},
          {"name":"internal","type":"string"},
          {"id":"m","name":"writer","type":"string","modelType":"LLM","defaultValue":"fast",
           "ui":{"exposed":true,"control":"model"}}],
         "invocation":{"version":1,"modelPolicies":{"m":[
           {"key":"fast","label":"快捷","ref":{"modelId":"private-row"}},
           {"key":"quality","label":"精细","ref":{"providerName":"vendor","modelName":"private-quality"}}
         ]}}}
        """;
    private final ModelService models = mock(ModelService.class);
    private final AgentInvocationBinding binding = new AgentInvocationBinding(models);
    private final AgentDefinition definition = AgentDefinition.builder()
            .id("a")
            .tenantId("tenant")
            .userInputFormJson(FORM)
            .modelProvider("fixed")
            .modelName("original")
            .instructions("{{topic}} {{ count }} {{writer}} {{internal}} {{user_id}} {{a.b}}")
            .invocationVersionId("v1")
            .build();

    private ModelEntity register(Map<String, String> ref, String name) {
        var row = new ModelEntity();
        row.setProviderName("vendor");
        row.setModelName(name);
        when(models.previewSelection("tenant", ModelType.LLM, ref)).thenReturn(row);
        when(models.selectionFeatures(row)).thenReturn(Set.of());
        return row;
    }

    @Test
    void appliesOnlyPublishedPublicVariablesOnceAndKeepsEachRunIndependent() {
        register(Map.of("modelId", "private-row"), "private-fast");
        register(Map.of("providerName", "vendor", "modelName", "private-quality"), "private-quality");
        binding.validatePublication(definition);
        var config = binding.config(definition, null);
        assertThat(JsonUtils.toJson(config)).contains("快捷", "精细").doesNotContain("private-", "vendor", "internal");
        var input = AgentRequest.builder()
                .query("hello")
                .conversationId("c")
                .timeoutMillis(123L)
                .onRunStarted(id -> {})
                .variables(Map.of(
                        "configRevision",
                        config.get("revision"),
                        "parameters",
                        Map.of("topic", "$1\\{{count}}", "internal", "secret", "writer", "quality")))
                .build();
        var bound = binding.bind(definition, input);
        assertThat(bound.definition().getUserInputFormJson()).isNull();
        assertThat(bound.definition().getInstructions())
                .isEqualTo("$1\\{{count}} 0 {{writer}} {{internal}} {{user_id}} {{a.b}}");
        assertThat(bound.definition().getModelName()).isEqualTo("private-quality");
        assertThat(bound.definition().getModelProvider()).isEqualTo("vendor");
        assertThat(bound.request().getVariables())
                .containsEntry("writer", "quality")
                .containsEntry("count", 0);
        assertThat(bound.request().getTimeoutMillis()).isEqualTo(123L);
        assertThat(bound.request().getConversationId()).isEqualTo("c");
        assertThat(bound.request().getOnRunStarted()).isSameAs(input.getOnRunStarted());
        assertThat(input.getVariables()).doesNotContainKey("count");
        var next = binding.bind(definition, AgentRequest.of("another"));
        assertThat(next.definition().getModelName()).isEqualTo("private-fast");
        assertThat(definition.getModelName()).isEqualTo("original");
        assertThat(definition.getInstructions()).startsWith("{{topic}}");
        assertThat(definition.getUserInputFormJson()).isEqualTo(FORM);
        var newer = definition.toBuilder().invocationVersionId("v2").build();
        assertThatThrownBy(() -> binding.bind(newer, input))
                .isInstanceOfSatisfying(
                        PlatformException.class, e -> assertThat(e.getCode()).isEqualTo("config_changed"));
        verify(models, never()).findOrMaterialize(anyString(), anyString(), anyString(), any());
    }

    @Test
    void requiresToolSupportAndRejectsUnknownOrDisabledChoicesBeforeInvokingRuntime() {
        var fast = register(Map.of("modelId", "private-row"), "private-fast");
        var precise = register(Map.of("providerName", "vendor", "modelName", "private-quality"), "private-quality");
        when(models.selectionFeatures(precise)).thenReturn(Set.of(ModelFeature.TOOL_CALL));
        var tools = definition.toBuilder().toolNames(List.of("search")).build();
        assertThat(JsonUtils.toJson(binding.config(tools, null)))
                .doesNotContain("快捷")
                .contains("精细");
        assertThatThrownBy(() -> binding.validatePublication(tools)).isInstanceOf(PlatformException.class);
        when(models.selectionFeatures(fast)).thenReturn(Set.of(ModelFeature.TOOL_CALL));
        binding.validatePublication(tools);
        when(models.previewSelection("tenant", ModelType.LLM, Map.of("modelId", "private-row")))
                .thenThrow(new PlatformException("disabled"));
        var runtime = mock(AgentRuntime.class);
        var registry = new AgentRuntimeRegistry(runtime, List.of(), List.of(binding));
        assertThatThrownBy(() -> registry.run(tools, AgentRequest.of("q")))
                .isInstanceOfSatisfying(
                        PlatformException.class, e -> assertThat(e.getCode()).isEqualTo("model_unavailable"));
        var forged = AgentRequest.builder()
                .variables(Map.of("writer", "private-quality"))
                .build();
        assertThatThrownBy(() -> registry.run(tools, forged)).isInstanceOf(PlatformException.class);
        verifyNoInteractions(runtime);
    }

    @Test
    void registryHandoffValidatesOwnFormRatherThanTheParentWorkflowRevision() {
        register(Map.of("modelId", "private-row"), "private-fast");
        register(Map.of("providerName", "vendor", "modelName", "private-quality"), "private-quality");
        var runtime = mock(AgentRuntimeExtension.class);
        when(runtime.runtimeType()).thenReturn("AGENTSCOPE");
        var registry = new AgentRuntimeRegistry(mock(AgentRuntime.class), List.of(runtime), List.of(binding));
        var inherited = AgentRequest.builder()
                .onRunStarted(id -> {})
                .variables(Map.of("configRevision", "parent", "topic", "draft"))
                .build();
        when(runtime.run(any(), any(), isNull(), isNull()))
                .thenReturn(AgentResponse.forConversation("c").complete("ok"));
        registry.run(definition, inherited);
        var actual = ArgumentCaptor.forClass(AgentDefinition.class);
        verify(runtime).run(actual.capture(), any(), isNull(), isNull());
        assertThat(actual.getValue().getModelName()).isEqualTo("private-fast");
        assertThat(actual.getValue().getInstructions()).startsWith("draft 0");
    }

    @Test
    void rejectsNonLlmAndMultipleModelFieldsAndPreservesFixedModelForTextOnly() {
        var video = definition.toBuilder()
                .userInputFormJson(FORM.replace("LLM", "VIDEO"))
                .build();
        assertThatThrownBy(() -> binding.validatePublication(video)).isInstanceOf(PlatformException.class);
        var two = FORM.replace(
                "{\"name\":\"internal\",\"type\":\"string\"}",
                "{\"name\":\"other\",\"modelType\":\"LLM\",\"ui\":{\"exposed\":true,\"control\":\"model\"}}");
        assertThatThrownBy(() -> binding.validatePublication(
                        definition.toBuilder().userInputFormJson(two).build()))
                .isInstanceOf(PlatformException.class);
        var ordinary = definition.toBuilder()
                .userInputFormJson(
                        """
            {"variables":[{"name":"topic","type":"string","ui":{"exposed":true,"control":"text"}}],
             "invocation":{"version":1}}
            """)
                .build();
        assertThat(binding.bind(ordinary, AgentRequest.of("hi")).definition().getModelName())
                .isEqualTo("original");
        verifyNoInteractions(models);
    }
}
