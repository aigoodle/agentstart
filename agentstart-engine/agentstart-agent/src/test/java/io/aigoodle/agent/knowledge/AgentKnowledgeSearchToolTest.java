package io.aigoodle.agent.knowledge;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRagConfig;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.rag.api.*;
import io.aigoodle.rag.spi.RagPipeline;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AgentKnowledgeSearchToolTest {
    private final RagPipeline pipeline = mock(RagPipeline.class);
    private final AgentDefinition definition = AgentDefinition.builder()
            .tenantId("tenant-a")
            .datasetIds(List.of("kb-a", "kb-b"))
            .ragConfig(new AgentRagConfig("优先现行制度", 3, 2, 4))
            .build();

    @Test
    void executesMultipleGeneratedQuestionsAndFollowupWithFixedDatasetScopeAndDeduplicatedSources() {
        when(pipeline.retrieve(any())).thenAnswer(call -> result(call.getArgument(0), "shared", "policy evidence"));
        var tool = new AgentKnowledgeSearchTool(pipeline, definition);
        inTenant("tenant-a", () -> {
            var first = (Map<?, ?>) tool.execute(Map.of("queries", List.of("费用规定", "费用规定", "审批要求")));
            assertThat((List<?>) first.get("evidence")).hasSize(1);
            assertThat(first.get("remainingQueries")).isEqualTo(1);
            var followup = (Map<?, ?>) tool.execute(Map.of("queries", List.of("具体例外")));
            assertThat(followup.get("remainingRounds")).isEqualTo(0);
            assertThat(followup.get("remainingQueries")).isEqualTo(0);
            var exhausted = (Map<?, ?>) tool.execute(Map.of("queries", List.of("第四个问题")));
            assertThat(exhausted.get("error").toString()).contains("budget exhausted");
            tool.execute(Map.of("queries", List.of("费用规定"))); // cache does not trigger another retrieval
        });
        ArgumentCaptor<RagRequest> requests = ArgumentCaptor.forClass(RagRequest.class);
        verify(pipeline, times(3)).retrieve(requests.capture());
        assertThat(requests.getAllValues()).extracting(RagRequest::query).containsExactly("费用规定", "审批要求", "具体例外");
        requests.getAllValues().forEach(request -> {
            assertThat(request.tenantId()).isEqualTo("tenant-a");
            assertThat(request.datasetIds()).containsExactly("kb-a", "kb-b");
            assertThat(request.policy().queryPlanning().strategy()).isEqualTo(RagPolicy.QueryStrategy.DIRECT);
            assertThat(request.policy().rerank().topN()).isEqualTo(4);
        });
    }

    @Test
    void rejectsCrossTenantCallsAndModelSuppliedDatasetOverrides() {
        var tool = new AgentKnowledgeSearchTool(pipeline, definition);
        inTenant("tenant-b", () -> assertThatThrownBy(() -> tool.execute(Map.of("queries", List.of("q"))))
                .isInstanceOf(SecurityException.class));
        inTenant("tenant-a", () -> {
            assertThatThrownBy(() -> tool.execute(Map.of("queries", List.of("q"), "datasetIds", List.of("foreign"))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tool.execute(Map.of("queries", List.of(" "))))
                    .isInstanceOf(IllegalArgumentException.class);
        });
        verifyNoInteractions(pipeline);
    }

    @Test
    void distinguishesPartialFailuresFromEmptyEvidenceAndBoundsReturnedContext() {
        when(pipeline.retrieve(any())).thenAnswer(call -> {
            RagRequest request = call.getArgument(0);
            if (request.query().equals("fail")) throw new IllegalStateException("offline");
            return result(request, "large", "x".repeat(30000));
        });
        inTenant("tenant-a", () -> {
            var tool = new AgentKnowledgeSearchTool(pipeline, definition);
            var result = (Map<?, ?>) tool.execute(Map.of("queries", List.of("fail", "good")));
            assertThat((List<?>) result.get("failures")).hasSize(1);
            assertThat((List<?>) result.get("evidence")).hasSize(1);
            Map<?, ?> evidence = (Map<?, ?>) ((List<?>) result.get("evidence")).getFirst();
            assertThat(evidence.get("content").toString()).hasSize(2000);
            assertThat(result.get("remainingQueries")).isEqualTo(1);
        });
    }

    @Test
    void restoredExecutionCannotResetRetrievalBudgets() {
        when(pipeline.retrieve(any())).thenAnswer(call -> result(call.getArgument(0), "segment", "evidence"));
        inTenant("tenant-a", () -> {
            var first = new AgentKnowledgeSearchTool(pipeline, definition);
            Object observation = first.execute(Map.of("queries", List.of("q1", "q2", "q3")));
            var resumed = new AgentKnowledgeSearchTool(pipeline, definition);
            resumed.restoreBudget(List.of(io.aigoodle.agent.api.AgentStep.observation(
                    io.aigoodle.common.util.JsonUtils.toJson(observation))));
            var blocked = (Map<?, ?>) resumed.execute(Map.of("queries", List.of("q4")));
            assertThat(blocked.get("error").toString()).contains("budget exhausted");
        });
        verify(pipeline, times(3)).retrieve(any());
    }

    @Test
    void builtinInstructionsIncludeDecompositionFollowupAndAdditiveUserGuidance() {
        String prompt = AgentKnowledgePrompt.instructions(definition);
        assertThat(prompt)
                .contains(
                        "multiple independent questions",
                        "call the tool again",
                        "优先现行制度",
                        "3 distinct",
                        "2 retrieval rounds");
        assertThat(AgentKnowledgePrompt.instructions(AgentDefinition.builder().build()))
                .isEmpty();
    }

    private static RagResult result(RagRequest request, String segmentId, String content) {
        return new RagResult(
                request.query(),
                null,
                List.of(new Evidence(
                        "kb-a", "doc", segmentId, 1, content, null, 0.9, null, null, List.of("q0"), Map.of())),
                Map.of());
    }

    private static void inTenant(String tenant, Runnable task) {
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId(tenant).userId("owner").build(), task);
    }
}
