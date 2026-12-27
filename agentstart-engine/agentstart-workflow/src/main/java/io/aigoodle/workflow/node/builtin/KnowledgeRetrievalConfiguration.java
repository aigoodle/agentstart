package io.aigoodle.workflow.node.builtin;

import io.aigoodle.knowledge.retrieve.RetrievalRequest;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.variable.VariableResolver;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
                .metadataFilter(metadataFilter(node, context))
                .build();
        return new KnowledgeRetrievalConfiguration(datasetIds(node, context), request);
    }

    /** Accept both older top-level fields and the nested designer fields, without dropping a constraint. */
    private static Map<String, Object> metadataFilter(NodeDef node, ExecutionContext context) {
        var filter = new LinkedHashMap<String, Object>();
        readFilter(node.get("metadataFilter"), node.get("metadataConditions"), filter, context);
        if (node.get("dataset") instanceof Map<?, ?> dataset)
            readFilter(dataset.get("metadataFilter"), dataset.get("metadataConditions"), filter, context);
        return filter.isEmpty() ? null : Map.copyOf(filter);
    }

    private static void readFilter(
            Object mode, Object conditions, Map<String, Object> filter, ExecutionContext context) {
        if (mode == null || "disabled".equals(mode)) return;
        if (mode instanceof Map<?, ?> values) {
            values.forEach((name, value) -> addCondition(filter, name, value));
            return;
        }
        if (!"condition".equals(mode) || !(conditions instanceof List<?> list) || list.isEmpty())
            throw new IllegalArgumentException("知识检索只支持手动元数据等值过滤，请检查过滤条件");
        for (Object raw : list) {
            if (!(raw instanceof Map<?, ?> condition)
                    || (condition.get("operator") != null
                            && !"IS".equalsIgnoreCase(condition.get("operator").toString())))
                throw new IllegalArgumentException("知识检索只支持元数据等值过滤");
            Object selector = condition.get("variableSelector");
            Object value = selector instanceof List<?> path && !path.isEmpty()
                    ? resolveSelector(selector, context)
                    : condition.get("value");
            addCondition(filter, condition.get("name"), value);
        }
    }

    private static void addCondition(Map<String, Object> filter, Object key, Object value) {
        if (!(key instanceof String name)
                || name.isBlank()
                || value == null
                || value.toString().isBlank()) throw new IllegalArgumentException("元数据过滤字段或变量值为空");
        Object previous = filter.putIfAbsent(name.trim(), value);
        if (previous != null && !previous.toString().equals(value.toString()))
            throw new IllegalArgumentException("元数据过滤条件冲突 " + name);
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
