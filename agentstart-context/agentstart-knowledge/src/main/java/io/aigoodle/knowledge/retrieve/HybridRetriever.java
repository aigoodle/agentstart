package io.aigoodle.knowledge.retrieve;

import io.aigoodle.knowledge.config.RetrievalConfig;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.SegmentEntity;
import io.aigoodle.knowledge.index.IndexDocument;
import io.aigoodle.knowledge.index.VectorSearchRequest;
import io.aigoodle.knowledge.index.VectorStoreManager;
import io.aigoodle.knowledge.mapper.SegmentMapper;
import io.aigoodle.knowledge.rerank.NoopReranker;
import io.aigoodle.knowledge.rerank.Reranker;
import io.aigoodle.knowledge.rerank.RerankerRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Retrieves candidates using dense vector similarity. When reranking is enabled,
 * candidates are passed through the {@link Reranker} chosen by {@link RetrievalConfig}.
 */
public class HybridRetriever {

    private final SegmentMapper segmentMapper;
    private final VectorStoreManager vectorStoreManager;
    private final RerankerRegistry rerankerRegistry;
    private final List<QueryTransformer> queryTransformers;

    public HybridRetriever(SegmentMapper segmentMapper, VectorStoreManager vectorStoreManager) {
        this(segmentMapper, vectorStoreManager, new RerankerRegistry(List.of(), new NoopReranker()));
    }

    public HybridRetriever(
            SegmentMapper segmentMapper, VectorStoreManager vectorStoreManager, RerankerRegistry rerankerRegistry) {
        this(segmentMapper, vectorStoreManager, rerankerRegistry, List.of(new DefaultQueryTransformer()));
    }

    public HybridRetriever(
            SegmentMapper segmentMapper,
            VectorStoreManager vectorStoreManager,
            RerankerRegistry rerankerRegistry,
            List<QueryTransformer> queryTransformers) {
        this.segmentMapper = segmentMapper;
        this.vectorStoreManager = vectorStoreManager;
        this.rerankerRegistry = rerankerRegistry;
        this.queryTransformers = queryTransformers == null ? List.of() : queryTransformers;
    }

    public List<RetrievedSegment> retrieve(DatasetEntity dataset, RetrievalConfig config, RetrievalRequest request) {
        if (!vectorStoreManager.hasVectorIndex(dataset)) return List.of();
        vectorStoreManager.requireSearchable(dataset);
        RetrievalPlan plan = RetrievalPlan.resolve(config, request);
        var scope = new SegmentScope(segmentMapper, dataset, request.getMetadataFilter());
        List<String> queries = queryVariants(request.getQuery(), config);
        Map<String, Double> vectorScores = new HashMap<>();
        for (String query : queries) {
            mergeMaximum(vectorScores, recallVectorScores(scope, query, plan));
        }

        Set<String> candidateIds = vectorScores.keySet();
        if (candidateIds.isEmpty()) {
            return List.of();
        }

        var segmentsById = scope.byId(candidateIds);
        List<RetrievedSegment> results = new ArrayList<>();
        for (String candidateId : candidateIds) {
            SegmentEntity segment = segmentsById.get(candidateId);
            if (segment == null) continue;
            Map<String, Object> metadata = scope.metadata(segment);
            double vectorScore = vectorScores.getOrDefault(candidateId, 0.0);
            Object parentContent = metadata.get("parentContent");
            results.add(RetrievedSegment.builder()
                    .segmentId(segment.getId())
                    .datasetId(segment.getDatasetId())
                    .documentId(segment.getDocumentId())
                    .position(segment.getPosition())
                    .content(segment.getContent())
                    .parentContent(parentContent == null ? null : String.valueOf(parentContent))
                    .vectorScore(vectorScore)
                    .score(vectorScore)
                    .metadata(metadata)
                    .build());
        }

        results.sort(Comparator.comparingDouble(RetrievedSegment::getScore)
                .reversed()
                .thenComparing(RetrievedSegment::getDocumentId)
                .thenComparing(RetrievedSegment::getPosition, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(RetrievedSegment::getSegmentId));

        if (config.isRerankEnabled() && !results.isEmpty()) {
            Reranker reranker = pickReranker(config);
            int rerankPool = Math.min(results.size(), Math.max(plan.topK(), config.getRerankPoolSize()));
            results = new ArrayList<>(reranker.rerank(request.getQuery(), results.subList(0, rerankPool), rerankPool));
        }

        List<RetrievedSegment> selectedResults = new ArrayList<>();
        Map<String, Integer> perDocument = new HashMap<>();
        for (RetrievedSegment result : results) {
            if (result.getScore() < plan.scoreThreshold()) {
                continue;
            }
            if (plan.maxChunksPerDocument() > 0
                    && perDocument.getOrDefault(result.getDocumentId(), 0) >= plan.maxChunksPerDocument()) {
                continue;
            }
            selectedResults.add(result);
            perDocument.merge(result.getDocumentId(), 1, Integer::sum);
            if (selectedResults.size() >= plan.topK()) {
                break;
            }
        }
        for (var result : selectedResults) {
            result.setExpandedContext(
                    scope.adjacent(result.getDocumentId(), result.getPosition(), config.getNeighborWindow()));
        }
        return selectedResults;
    }

    private List<String> queryVariants(String query, RetrievalConfig config) {
        if (!config.isQueryExpansionEnabled()) return List.of(query);
        Set<String> variants = new LinkedHashSet<>();
        variants.add(query);
        String current = query;
        for (QueryTransformer transformer : queryTransformers.stream()
                .sorted(Comparator.comparingInt(QueryTransformer::getOrder))
                .toList()) {
            for (String candidate : transformer.transform(current)) {
                if (candidate != null && !candidate.isBlank()) variants.add(candidate);
            }
        }
        return variants.stream()
                .limit(Math.max(1, config.getMaxQueryVariants()))
                .toList();
    }

    private static void mergeMaximum(Map<String, Double> target, Map<String, Double> source) {
        source.forEach((id, score) -> target.merge(id, score, Math::max));
    }

    private Map<String, Double> recallVectorScores(SegmentScope scope, String query, RetrievalPlan plan) {
        Map<String, Double> scores = new HashMap<>();
        VectorSearchRequest searchRequest = VectorSearchRequest.builder()
                .query(query)
                .topK(plan.recallLimit())
                .similarityThreshold(0.0)
                .filter(document -> scope.active(document.getPayload().get("indexVersionId"))
                        && scope.matches(document.getPayload()))
                .build();
        List<IndexDocument> documents =
                vectorStoreManager.getStore(scope.dataset()).similaritySearch(searchRequest);
        if (documents == null) {
            return scores;
        }
        for (IndexDocument document : documents) {
            if (!scope.active(document.getPayload().get("indexVersionId")) || !scope.matches(document.getPayload())) {
                continue;
            }
            Object segmentId = document.getPayload().get("segmentId");
            if (segmentId != null) {
                scores.put(segmentId.toString(), document.getScore() == null ? 0.0 : document.getScore());
            }
        }
        return scores;
    }

    private Reranker pickReranker(RetrievalConfig config) {
        String name = config.getRerankerName();
        // Convention: when a rerankModelId is configured but no explicit name is set,
        // route to the model-based reranker automatically.
        if ((name == null || name.isBlank())
                && config.getRerankModelId() != null
                && !config.getRerankModelId().isBlank()) {
            name = "model";
        }
        return rerankerRegistry.get(name);
    }
}
