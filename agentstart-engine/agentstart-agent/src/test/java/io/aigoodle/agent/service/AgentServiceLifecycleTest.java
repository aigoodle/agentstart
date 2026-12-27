package io.aigoodle.agent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.agent.api.ChatArtifactTurn;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.hitl.ApprovalGate;
import io.aigoodle.agent.mapper.AppMapper;
import io.aigoodle.agent.runtime.AgentRunEvent;
import io.aigoodle.agent.runtime.InMemoryAgentRunStore;
import io.aigoodle.agent.strategy.AgentStrategy;
import io.aigoodle.agent.strategy.AgentStrategyRegistry;
import io.aigoodle.agent.strategy.ReActStrategy;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.tool.ToolDefinition;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class AgentServiceLifecycleTest {

    @Test
    void createsAnAgentInTheDefaultTenantWhenTenantIsBlank() {
        Dependencies dependencies = new Dependencies();
        doAnswer(invocation -> {
                    invocation.<AppEntity>getArgument(0).setId("agent-1");
                    return 1;
                })
                .when(dependencies.appMapper)
                .insert(any(AppEntity.class));
        AgentService agentService = dependencies.createService();

        agentService.create(
                SaveAppRequest.builder().tenantId(" ").name("Researcher").build());

        ArgumentCaptor<AppEntity> insertedAgent = ArgumentCaptor.forClass(AppEntity.class);
        verify(dependencies.appMapper).insert(insertedAgent.capture());
        assertThat(insertedAgent.getValue().getTenantId()).isEqualTo("default");
        assertThat(insertedAgent.getValue().getName()).isEqualTo("Researcher");
    }

    @Test
    void deletesTheModelSidecarBeforeItsCatalogEntry() {
        Dependencies dependencies = new Dependencies();
        AppEntity owned = new AppEntity();
        owned.setId("agent-1");
        owned.setTenantId("default");
        when(dependencies.appMapper.selectOne(any())).thenReturn(owned);
        AgentService agentService = dependencies.createService();

        agentService.delete("agent-1");

        InOrder deletionOrder = inOrder(dependencies.modelConfigService, dependencies.appMapper);
        deletionOrder.verify(dependencies.modelConfigService).deleteByAppId("default", "agent-1");
        deletionOrder.verify(dependencies.appMapper).delete(any());
    }

    @Test
    void tenantScopedManagementCannotAdoptOrDeleteAnUnownedAgent() {
        Dependencies dependencies = new Dependencies();
        when(dependencies.appMapper.selectOne(any())).thenReturn(null);
        AgentService agentService = dependencies.createService();

        assertThatThrownBy(() -> agentService.update(
                        "tenant-b",
                        "tenant-a-agent",
                        SaveAppRequest.builder()
                                .tenantId("tenant-b")
                                .name("stolen")
                                .build()))
                .hasMessageContaining("Application not found");
        assertThatThrownBy(() -> agentService.delete("tenant-b", "tenant-a-agent"))
                .hasMessageContaining("Application not found");

        verify(dependencies.appMapper, never()).update(any(), any());
        verify(dependencies.appMapper, never()).delete(any());
        verify(dependencies.modelConfigService, never()).deleteByAppId(anyString());
    }

    @Test
    void unconfiguredServiceCannotBypassTheRuntimeRegistry() {
        Dependencies dependencies = new Dependencies();
        var service = dependencies.createService();
        assertThatThrownBy(() -> service.runDefinition(new AgentDefinition(), AgentRequest.of("hello")))
                .hasMessageContaining("registry is not installed");
        verifyNoInteractions(dependencies.strategyRegistry);
    }

    @Test
    void generatesAConversationIdWhenTheRequestContainsOnlyWhitespace() {
        Dependencies dependencies = new Dependencies();
        AgentStrategy strategy = mock(AgentStrategy.class);
        AgentResponse strategyResponse = new AgentResponse();
        when(dependencies.strategyRegistry.get(any())).thenReturn(strategy);
        when(strategy.run(any())).thenReturn(strategyResponse);
        when(dependencies.modelService.getModelClient(anyString(), anyString(), anyString()))
                .thenReturn(mock(ModelClient.class));
        AgentService agentService = dependencies.createService();
        AgentDefinition definition = AgentDefinition.builder()
                .id("agent-1")
                .tenantId("default")
                .name("Researcher")
                .modelProvider("openai")
                .modelName("gpt-test")
                .toolNames(List.of("unregistered-tool"))
                .memoryEnabled(false)
                .build();

        AgentResponse response = agentService.runStandalone(
                definition,
                AgentRequest.builder().query("Hello").conversationId(" ").build(),
                null,
                null);

        assertThat(response.getConversationId()).isNotBlank();
        assertThat(response.getConversationId()).isNotEqualTo(" ");
    }

    @Test
    void suppliesTemporaryFileContextButPersistsOnlyTheOriginalQueryAndCompactReply() {
        var dependencies = new Dependencies();
        var strategy = mock(AgentStrategy.class);
        when(dependencies.strategyRegistry.get(any())).thenReturn(strategy);
        when(dependencies.modelService.getModelClient(anyString(), anyString(), anyString()))
                .thenReturn(mock(ModelClient.class));
        var turn = mock(ChatArtifactTurn.class, CALLS_REAL_METHODS);
        when(turn.instructions()).thenReturn("format rule");
        when(turn.context(false)).thenReturn("private material");
        when(turn.project("raw")).thenReturn("card");
        when(strategy.run(any())).thenAnswer(invocation -> {
            var context = invocation.<io.aigoodle.agent.strategy.AgentRunContext>getArgument(0);
            assertThat(context.getQuery()).isEqualTo("question");
            assertThat(context.getDefinition().getInstructions()).isEqualTo("original\n\nformat rule");
            assertThat(context.getFileContext().getRole()).isEqualTo(io.aigoodle.ai.chat.MessageRole.USER);
            assertThat(context.getFileContext().getTextContent()).isEqualTo("private material");
            return AgentResponse.forConversation(context.getConversationId()).complete("raw");
        });
        var definition = AgentDefinition.builder()
                .id("agent-1").tenantId("default").instructions("original")
                .modelProvider("openai").modelName("gpt-test").memoryEnabled(false).build();
        var request = AgentRequest.builder()
                .conversationId("chat").query("question").chatArtifactTurn(turn).build();
        var response = dependencies.createService().runStandalone(definition, request, null, null);

        assertThat(response.getText()).isEqualTo("raw");
        assertThat(definition.getInstructions()).isEqualTo("original");
        verify(turn).disableRecall();
        verify(turn).context(false);
        verify(dependencies.memory).rememberTranscript(
                eq("default"), any(), eq("chat"), eq("question"), eq("card"), eq("agent-1"));
    }

    @Test
    void reactApprovalCheckpointDoesNotPersistTemporaryMaterial() {
        var tool = mock(ToolDefinition.class);
        when(tool.name()).thenReturn("review");
        var client = mock(ModelClient.class);
        var prompt = mock(ModelClient.Request.class, org.mockito.Mockito.RETURNS_SELF);
        var result = mock(ModelClient.Result.class);
        when(client.prompt()).thenReturn(prompt);
        when(prompt.call()).thenReturn(result);
        when(result.content()).thenReturn("Action: review\nAction Input: {}");
        var definition = AgentDefinition.builder().approvalRequiredTools(java.util.Set.of("review")).build();
        var turn = mock(ChatArtifactTurn.class, CALLS_REAL_METHODS);
        when(turn.context(true)).thenReturn("private material");
        var context = io.aigoodle.agent.strategy.AgentRunContext.builder()
                .definition(definition)
                .query("question")
                .fileContext(io.aigoodle.agent.context.ArtifactPrompt.userMessage(turn, true))
                .chatClient(client)
                .tools(List.of(tool))
                .approvalGate(call -> ApprovalGate.Decision.PENDING)
                .build();
        var response = new ReActStrategy().run(context);
        assertThat(response.getStatus()).isEqualTo(AgentResponse.Status.AWAITING_APPROVAL);
        assertThat(response.getCheckpoint().stateJson()).contains("question").doesNotContain("private material");
    }

    @Test
    void strictPublishedDefinitionCannotInheritFilePromptOrProjection() {
        var turn = mock(ChatArtifactTurn.class, CALLS_REAL_METHODS);
        var request = AgentRequest.builder().query("question").chatArtifactTurn(turn).build();
        var definition = AgentDefinition.builder().outputSchema(java.util.Map.of("type", "object")).build();
        var bounded = request.forOutputContract(definition);
        verify(turn).disableProjection();
        assertThat(bounded.getChatArtifactTurn()).isNull();
        assertThat(bounded.getQuery()).isEqualTo("question");
    }

    @Test
    void persistsReasoningStepsEvenWithoutAnSseListener() {
        Dependencies dependencies = new Dependencies();
        InMemoryAgentRunStore store = new InMemoryAgentRunStore();
        AgentStrategy strategy = mock(AgentStrategy.class);
        when(dependencies.strategyRegistry.get(any())).thenReturn(strategy);
        when(dependencies.modelService.getModelClient(anyString(), anyString(), anyString()))
                .thenReturn(mock(ModelClient.class));
        doAnswer(invocation -> {
                    var context = invocation.<io.aigoodle.agent.strategy.AgentRunContext>getArgument(0);
                    context.publishStep(AgentStep.of(AgentStep.Kind.THOUGHT, "inspect"));
                    context.publishStep(AgentStep.observation("evidence"));
                    AgentResponse response = AgentResponse.forConversation(context.getConversationId());
                    response.complete("done");
                    return response;
                })
                .when(strategy)
                .run(any());
        AgentService service = new AgentService(
                dependencies.appMapper,
                dependencies.modelConfigService,
                dependencies.modelService,
                dependencies.toolRegistry,
                dependencies.strategyRegistry,
                dependencies.memory,
                dependencies.approvalGate,
                store);
        AgentDefinition definition = AgentDefinition.builder()
                .id("agent-1")
                .tenantId("tenant-a")
                .modelProvider("openai")
                .modelName("gpt-test")
                .memoryEnabled(false)
                .build();

        AgentResponse response = service.runStandalone(definition, AgentRequest.of("hello"), null, null);

        assertThat(store.events("tenant-a", response.getRunId(), 0, 20))
                .extracting(AgentRunEvent::type)
                .containsSubsequence("STEP_THOUGHT", "STEP_OBSERVATION", "RUN_COMPLETED");
    }

    private static final class Dependencies {

        private final AppMapper appMapper = mock(AppMapper.class);
        private final AppModelConfigService modelConfigService = mock(AppModelConfigService.class);
        private final ModelService modelService = mock(ModelService.class);
        private final ToolRegistry toolRegistry = mock(ToolRegistry.class);
        private final AgentStrategyRegistry strategyRegistry = mock(AgentStrategyRegistry.class);
        private final MemoryManager memory = mock(MemoryManager.class);
        private final ApprovalGate approvalGate = mock(ApprovalGate.class);

        AgentService createService() {
            return new AgentService(
                    appMapper, modelConfigService, modelService, toolRegistry, strategyRegistry, memory, approvalGate);
        }
    }
}
