package io.aigoodle.knowledge.rag;

import io.aigoodle.knowledge.config.RetrievalConfig;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.retrieve.RetrievalRequest;
import io.aigoodle.knowledge.retrieve.RetrievedSegment;
import io.aigoodle.rag.api.Evidence;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.api.RagResult;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Resolves saved defaults, test drafts, caller overrides and fixed dataset constraints in one place. */
public final class RetrievalPolicies {
    private RetrievalPolicies() {}

    public static RagPolicy resolve(RetrievalConfig config, RagPolicy draft) {
        RagPolicy saved = config == null ? null : config.getRagPolicy();
        if (saved != null) validate(saved);
        if (draft == null) return saved == null ? legacy(config, null) : saved;
        validate(draft);
        if (saved == null || saved.equals(draft)) return draft;
        var filters = RagRequest.intersect(
                saved.retrieval().metadataFilter(), draft.retrieval().metadataFilter());
        var retrieval = draft.retrieval();
        return new RagPolicy(
                draft.queryPlanning(),
                new RagPolicy.Retrieval(
                        retrieval.channels(),
                        retrieval.candidateLimitPerQuery(),
                        retrieval.parallelism(),
                        filters,
                        retrieval.scoreThreshold(),
                        retrieval.maxChunksPerDocument()),
                draft.fusion(),
                draft.rerank(),
                draft.context(),
                budget(saved.budget(), draft.budget()));
    }

    private static void validate(RagPolicy policy) {
        if (policy.queryPlanning() == null
                || policy.retrieval() == null
                || policy.fusion() == null
                || policy.rerank() == null
                || policy.context() == null
                || policy.budget() == null) throw new IllegalArgumentException("RAG 检索策略不完整");
        if (policy.budget().maxCandidates() < 1
                || policy.budget().maxEvidenceItems() < 1
                || policy.budget().maxQueries() < 1
                || policy.context().maxTokens() < 1
                || policy.rerank().topN() < 1
                || policy.retrieval().candidateLimitPerQuery() < 1)
            throw new IllegalArgumentException("RAG 查询、候选、返回数量及上下文预算必须大于零");
    }

    private static RagPolicy legacy(RetrievalConfig config, Integer requestedTopK) {
        var defaults = RagPolicy.defaults();
        if (config == null) return defaults;
        int topK = Math.max(1, requestedTopK == null ? config.getTopK() : requestedTopK);
        int pool = Math.max(topK, config.getRerankPoolSize());
        int candidates =
                config.isRerankEnabled() ? pool : Math.multiplyExact(topK, Math.max(1, config.getRecallMultiplier()));
        String model = config.getRerankModelId();
        String provider = config.getRerankerName();
        if (provider == null || provider.isBlank()) provider = model == null || model.isBlank() ? "score" : "model";
        if ("noop".equalsIgnoreCase(provider)) provider = "score";
        var budget = defaults.budget();
        return new RagPolicy(
                defaults.queryPlanning(),
                new RagPolicy.Retrieval(
                        defaults.retrieval().channels(),
                        candidates,
                        defaults.retrieval().parallelism(),
                        Map.of(),
                        config.getScoreThreshold(),
                        config.getMaxChunksPerDocument()),
                defaults.fusion(),
                new RagPolicy.Rerank(
                        config.isRerankEnabled(),
                        provider,
                        model,
                        pool,
                        topK,
                        defaults.rerank().timeout(),
                        true),
                new RagPolicy.Context(
                        true,
                        config.getNeighborWindow(),
                        true,
                        false,
                        null,
                        defaults.context().maxTokens()),
                new RagPolicy.Budget(
                        budget.maxQueries(),
                        budget.maxRetrievalRounds(),
                        budget.maxLlmCalls(),
                        Math.max(budget.maxCandidates(), candidates),
                        Math.max(budget.maxEvidenceItems(), topK),
                        budget.timeout()));
    }

    public static RagRequest request(DatasetEntity dataset, RetrievalConfig config, RetrievalRequest input) {
        var policy = config == null || config.getRagPolicy() == null
                ? legacy(config, input.getTopK())
                : resolve(config, null);
        var effective = overrides(policy, input.getTopK(), input.getScoreThreshold(), policy.budget(), false);
        return new RagRequest(
                dataset.getTenantId(),
                List.of(dataset.getId()),
                input.getQuery(),
                null,
                effective,
                input.getMetadataFilter());
    }

    static RagPolicy forAgent(RetrievalConfig config, RagPolicy limits) {
        var policy = resolve(config, null);
        return overrides(policy, limits.rerank().topN(), null, budget(policy.budget(), limits.budget()), true);
    }

    private static RagPolicy overrides(
            RagPolicy policy, Integer topK, Double threshold, RagPolicy.Budget budget, boolean agent) {
        var retrieval = policy.retrieval();
        var rerank = policy.rerank();
        int count = Math.min(budget.maxEvidenceItems(), topK == null ? rerank.topN() : topK);
        if (count < 1) throw new IllegalArgumentException("Top K must be positive");
        boolean allowRerank = budget.maxLlmCalls() > 0 || !"model".equalsIgnoreCase(rerank.provider());
        return new RagPolicy(
                agent ? RagPolicy.defaults().queryPlanning() : policy.queryPlanning(),
                new RagPolicy.Retrieval(
                        retrieval.channels(),
                        Math.min(budget.maxCandidates(), retrieval.candidateLimitPerQuery()),
                        retrieval.parallelism(),
                        retrieval.metadataFilter(),
                        threshold == null ? retrieval.scoreThreshold() : threshold,
                        retrieval.maxChunksPerDocument()),
                policy.fusion(),
                new RagPolicy.Rerank(
                        rerank.enabled() && allowRerank,
                        rerank.provider(),
                        rerank.model(),
                        rerank.candidateLimit(),
                        count,
                        rerank.timeout(),
                        rerank.failOpen()),
                policy.context(),
                budget);
    }

    private static RagPolicy.Budget budget(RagPolicy.Budget a, RagPolicy.Budget b) {
        return new RagPolicy.Budget(
                Math.min(a.maxQueries(), b.maxQueries()),
                Math.min(a.maxRetrievalRounds(), b.maxRetrievalRounds()),
                Math.min(a.maxLlmCalls(), b.maxLlmCalls()),
                Math.min(a.maxCandidates(), b.maxCandidates()),
                Math.min(a.maxEvidenceItems(), b.maxEvidenceItems()),
                earlier(a.timeout(), b.timeout()));
    }

    private static Duration earlier(Duration a, Duration b) {
        return a == null || (b != null && b.compareTo(a) < 0) ? b : a;
    }

    static double score(Evidence item) {
        if (item.rerankScore() != null) return item.rerankScore();
        return item.fusionScore() != null ? item.fusionScore() : item.retrievalScore();
    }

    /** Preserve the legacy response while passing only the bounded, policy-approved context to consumers. */
    public static List<RetrievedSegment> segments(RagResult result) {
        return result.evidence().stream()
                .map(item -> {
                    boolean parentExpanded = "parent".equals(item.metadata().get("contextSource"));
                    boolean expanded = item.context() != null && !item.context().equals(item.content());
                    Object scores = item.metadata().get("ragChannelScores");
                    double vectorScore =
                            scores instanceof Map<?, ?> channels && channels.get("VECTOR") instanceof Number score
                                    ? score.doubleValue()
                                    : item.retrievalScore();
                    return RetrievedSegment.builder()
                            .segmentId(item.segmentId())
                            .datasetId(item.datasetId())
                            .documentId(item.documentId())
                            .position(item.position())
                            .content(item.content())
                            .parentContent(parentExpanded ? item.context() : null)
                            .expandedContext(expanded && !parentExpanded ? item.context() : null)
                            .score(score(item))
                            .vectorScore(vectorScore)
                            .metadata(item.metadata())
                            .build();
                })
                .toList();
    }
}
