package io.aigoodle.knowledge.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.aigoodle.knowledge.config.RetrievalConfig;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.api.RetrievalCandidate;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RetrievalPoliciesTest {
    private final RagPolicy defaults = RagPolicy.defaults();

    @Test
    void agentInheritsChannelsAndContextButDoesNotPlanTwiceOrExceedItsBudget() {
        var config = RetrievalConfig.vector();
        var saved = new RagPolicy(
                new RagPolicy.QueryPlanning(RagPolicy.QueryStrategy.MULTI_QUERY, "planner", 4, true),
                new RagPolicy.Retrieval(List.of(RagPolicy.Channel.SPARSE), 20, 1, Map.of("lang", "zh"), null, 1),
                defaults.fusion(),
                new RagPolicy.Rerank(true, "model", "rank", 20, 8, Duration.ofSeconds(5), true),
                new RagPolicy.Context(false, 2, true, false, null, 500),
                defaults.budget());
        config.setRagPolicy(saved);
        var limits = new RagPolicy(
                defaults.queryPlanning(),
                defaults.retrieval(),
                defaults.fusion(),
                defaults.rerank(),
                defaults.context(),
                new RagPolicy.Budget(1, 1, 0, 10, 3, Duration.ofSeconds(5)));
        var actual = RetrievalPolicies.forAgent(config, limits);
        assertThat(actual.queryPlanning().strategy()).isEqualTo(RagPolicy.QueryStrategy.DIRECT);
        assertThat(actual.retrieval().channels()).containsExactly(RagPolicy.Channel.SPARSE);
        assertThat(actual.retrieval().candidateLimitPerQuery()).isEqualTo(10);
        assertThat(actual.retrieval().maxChunksPerDocument()).isOne();
        assertThat(actual.retrieval().metadataFilter()).containsEntry("lang", "zh");
        assertThat(actual.rerank().topN()).isEqualTo(3);
        assertThat(actual.rerank().enabled()).isFalse();
        assertThat(actual.context()).isEqualTo(saved.context());
        assertThat(actual.budget()).isEqualTo(limits.budget());
    }

    @Test
    void preservesLegacyWeightedRerankingAndRecallSettings() {
        var config = RetrievalConfig.vector();
        config.setTopK(2);
        config.setRerankEnabled(true);
        config.setRerankPoolSize(24);
        config.setNeighborWindow(1);
        var effective = RetrievalPolicies.resolve(config, null);
        assertThat(effective.rerank().provider()).isEqualTo("weighted");
        assertThat(effective.rerank().topN()).isEqualTo(2);
        assertThat(effective.context().neighborWindow()).isOne();
        assertThat(effective.retrieval().candidateLimitPerQuery()).isEqualTo(24);
    }

    @Test
    void modelRerankerUsesTheRequestTenantAndDoesNotSwallowAStrictFailure() {
        var models = mock(ModelService.class);
        when(models.getModelClient("owner", "model-id")).thenThrow(new IllegalStateException("offline"));
        var request = new RagRequest("owner", List.of("dataset"), "query", null, defaults, null);
        var candidate = new RetrievalCandidate(
                "dataset", "doc", "segment", 0, "text", null, .9, RagPolicy.Channel.VECTOR, "q", Map.of());
        var policy = new RagPolicy.Rerank(true, "model", "model-id", 10, 5, Duration.ofSeconds(5), false);
        assertThatThrownBy(() ->
                        new KnowledgeModelRagReranker(models).rerankForRequest(request, List.of(candidate), policy))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("offline");
        verify(models).getModelClient("owner", "model-id");
    }
}
