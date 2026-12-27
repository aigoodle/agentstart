package io.aigoodle.rag.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record RagRequest(
        String tenantId,
        List<String> datasetIds,
        String query,
        String conversationId,
        RagPolicy policy,
        Map<String, Object> metadataFilter,
        boolean agentQuery) {

    /** Compatibility constructor for ordinary requests with a complete retrieval policy. */
    public RagRequest(
            String tenantId,
            List<String> datasetIds,
            String query,
            String conversationId,
            RagPolicy policy,
            Map<String, Object> metadataFilter) {
        this(tenantId, datasetIds, query, conversationId, policy, metadataFilter, false);
    }

    /** Agent questions have already been planned. The caller supplies budgets, each dataset supplies its strategy. */
    public static RagRequest forAgent(String tenantId, List<String> datasetIds, String query, RagPolicy limits) {
        return new RagRequest(tenantId, datasetIds, query, null, limits, null, true);
    }

    public RagRequest {
        datasetIds = datasetIds == null ? List.of() : List.copyOf(datasetIds);
        policy = policy == null ? RagPolicy.defaults() : policy;
        metadataFilter =
                intersect(policy.retrieval() == null ? null : policy.retrieval().metadataFilter(), metadataFilter);
    }

    /** Equality constraints are conjunctive. An override must never erase a more restrictive condition. */
    public static Map<String, Object> intersect(Map<String, Object> fixed, Map<String, Object> requested) {
        var merged = new LinkedHashMap<String, Object>();
        if (fixed != null) merged.putAll(fixed);
        if (requested != null) {
            requested.forEach((key, value) -> {
                if (merged.containsKey(key) && !String.valueOf(merged.get(key)).equals(String.valueOf(value)))
                    throw new IllegalArgumentException("Conflicting metadata filter: " + key);
                merged.put(key, value);
            });
        }
        if (merged.containsKey(null) || merged.containsValue(null))
            throw new IllegalArgumentException("Metadata filter keys and values must be non-null");
        return Map.copyOf(merged);
    }
}
