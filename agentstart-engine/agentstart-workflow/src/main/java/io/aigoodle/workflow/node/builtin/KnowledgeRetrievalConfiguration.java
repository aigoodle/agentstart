package io.aigoodle.workflow.node.builtin;

import io.aigoodle.knowledge.retrieve.RetrievalRequest;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.variable.VariableResolver;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Normalized datasets and retrieval request for a knowledge workflow node. */
record KnowledgeRetrievalConfiguration(List<String> datasetIds, RetrievalRequest retrievalRequest) {

    private static final int DEFAULT_TOP_K = 5;

    KnowledgeRetrievalConfiguration {
        datasetIds = List.copyOf(datasetIds);
    }

    static KnowledgeRetrievalConfiguration from(NodeDef node, ExecutionContext context) {
        Object selectedQuery = resolveSelector(node.get("queryVariableSelector"), context);
        String query = selectedQuery == null
                ? VariableResolver.render(node.getString("query", "{{#sys.query#}}"), context.getPool())
                : String.valueOf(selectedQuery);
        RetrievalRequest request = RetrievalRequest.builder()
                .query(query)
                .topK(node.getInt("topK", DEFAULT_TOP_K))
                .build();
        return new KnowledgeRetrievalConfiguration(datasetIds(node, context), request);
    }

    static List<String> datasetIds(NodeDef node, ExecutionContext context) {
        Object datasetIds = node.get("datasetIds");
        if (node.get("dataset") instanceof Map<?, ?> dataset) {
            if (Boolean.TRUE.equals(dataset.get("dynamic"))) {
                // Dynamic selection is authoritative, including when it resolves to no datasets.
                if (context == null) return List.of();
                datasetIds = resolveSelector(dataset.get("dynamicVariableSelector"), context);
            } else if (dataset.containsKey("datasets")) {
                datasetIds = dataset.get("datasets");
            }
        }
        return normalizeDatasetIds(datasetIds);
    }

    private static Object resolveSelector(Object selector, ExecutionContext context) {
        if (!(selector instanceof List<?> path) || path.isEmpty()) {
            return null;
        }
        return context.getPool()
                .get(String.join(".", path.stream().map(String::valueOf).toList()));
    }

    boolean hasDatasets() {
        return !datasetIds.isEmpty();
    }

    private static List<String> normalizeDatasetIds(Object configuredDatasetIds) {
        Set<String> uniqueIds = new LinkedHashSet<>();
        if (configuredDatasetIds instanceof List<?> identifiers) {
            identifiers.forEach(identifier -> addDatasetId(uniqueIds, identifier));
        } else {
            addDatasetId(uniqueIds, configuredDatasetIds);
        }
        return new ArrayList<>(uniqueIds);
    }

    private static void addDatasetId(Set<String> datasetIds, Object configuredId) {
        if (configuredId instanceof Map<?, ?> dataset) {
            configuredId = dataset.get("id");
        }
        if (configuredId == null) {
            return;
        }
        String datasetId = String.valueOf(configuredId).trim();
        if (!datasetId.isEmpty()) {
            datasetIds.add(datasetId);
        }
    }
}
