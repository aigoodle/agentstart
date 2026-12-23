package io.aigoodle.agent.knowledge;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.config.AgentProperties;
import io.aigoodle.agent.context.DefaultAgentContextEngine;
import io.aigoodle.agent.hitl.AutoApproveGate;
import io.aigoodle.agent.mapper.AppMapper;
import io.aigoodle.agent.runtime.InMemoryAgentRunStore;
import io.aigoodle.agent.service.*;
import io.aigoodle.agent.strategy.AgentStrategyRegistry;
import io.aigoodle.agent.strategy.ReActStrategy;
import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.rag.api.*;
import io.aigoodle.rag.spi.RagPipeline;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.tool.execution.ToolExecutionGateway;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class AgentKnowledgeRuntimeTest {
    @Test
    void nativeAgentUsesModelGeneratedQuestionsThenRetrievesAgainBeforeAnswering() {
        var calls = new AtomicInteger();
        ChatModel model = mock(ChatModel.class);
        when(model.stream(any(), any(), any())).thenAnswer(call -> {
            List<ChatMessage> prompt = call.getArgument(0);
            assertThat(prompt.getFirst().getTextContent()).contains("multiple independent questions", "优先现行制度");
            int round = calls.incrementAndGet();
            String text =
                    switch (round) {
                        case 1 -> "Thought: split request\nAction: agent_knowledge_search\nAction Input: {\"queries\":[\"报销规则\",\"审批要求\"]}";
                        case 2 -> {
                            assertThat(prompt.getLast().getTextContent()).contains("制度证据", "remainingQueries");
                            yield "Thought: check exceptions\nAction: agent_knowledge_search\nAction Input: {\"queries\":[\"例外情形\"]}";
                        }
                        default -> "Thought: evidence is sufficient\nFinal Answer: 根据制度证据回答 [kb/doc/segment]";
                    };
            return Flux.just(ChatResponse.builder()
                    .content(List.of(TextBlock.builder().text(text).build()))
                    .build());
        });
        var models = mock(ModelService.class);
        when(models.getModelClient("tenant-a", "scripted", "offline")).thenReturn(ModelClient.create(model));
        var pipeline = mock(RagPipeline.class);
        when(pipeline.retrieve(any())).thenAnswer(call -> {
            RagRequest request = call.getArgument(0);
            return new RagResult(
                    request.query(),
                    null,
                    List.of(new Evidence(
                            "kb", "doc", "segment", 0, "制度证据", null, 0.9, null, null, List.of(), Map.of())),
                    Map.of());
        });
        var apps = mock(AppMapper.class);
        var configs = mock(AppModelConfigService.class);
        var tools = new ToolRegistry(List.of(), List.of());
        var memory = mock(MemoryManager.class);
        var service = new AgentService(
                apps,
                configs,
                models,
                tools,
                new AgentStrategyRegistry(List.of(new ReActStrategy())),
                memory,
                new AutoApproveGate(),
                new InMemoryAgentRunStore(),
                ToolExecutionGateway.direct(),
                new DefaultAgentContextEngine(memory, new AgentProperties()),
                List.of(),
                SkillResolver.none(),
                new AgentToolResolver(apps, configs, tools, () -> pipeline));
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId("tenant-a").userId("owner").build(), () -> {
                    var response = service.runStandalone(
                            AgentDefinition.builder()
                                    .id("agent")
                                    .tenantId("tenant-a")
                                    .modelProvider("scripted")
                                    .modelName("offline")
                                    .memoryEnabled(false)
                                    .datasetIds(List.of("kb"))
                                    .ragConfig(new AgentRagConfig("优先现行制度", 6, 3, 6))
                                    .build(),
                            AgentRequest.of("报销规则和审批要求是什么，有例外吗？"),
                            null,
                            null);
                    assertThat(response.isCompleted()).isTrue();
                    assertThat(response.getText()).contains("根据制度证据回答");
                    assertThat(response.getSteps().stream()
                                    .filter(step -> AgentKnowledgeSearchTool.NAME.equals(step.getAction()))
                                    .count())
                            .isEqualTo(2);
                });
        verify(pipeline, times(3)).retrieve(any());
        assertThat(calls.get()).isEqualTo(3);
    }
}
