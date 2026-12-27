package io.aigoodle.agent.knowledge;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRagConfig;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.api.RagResult;
import io.aigoodle.rag.spi.RagPipeline;
import io.aigoodle.tool.ToolDefinition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Call-owned, tenant-bound retrieval tool. Dataset IDs are never supplied by the model. */
public final class AgentKnowledgeSearchTool implements ToolDefinition {
    public static final String NAME = "agent_knowledge_search";
    private final RagPipeline pipeline;
    private final String tenant;
    private final List<String> datasets;
    private final AgentRagConfig config;
    private final Map<String, RagResult> cache = new LinkedHashMap<>();
    private int rounds;
    private int usedQueries;

    public AgentKnowledgeSearchTool(RagPipeline pipeline, AgentDefinition definition) {
        this.pipeline = Objects.requireNonNull(pipeline, "Agent knowledge retrieval requires RagPipeline");
        this.tenant = definition.getTenantId() == null ? "default" : definition.getTenantId();
        this.datasets = List.copyOf(definition.getDatasetIds());
        this.config = definition.getRagConfig();
        if (datasets.isEmpty()) throw new IllegalArgumentException("Select at least one knowledge base");
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "Search the configured knowledge bases with one or multiple model-generated questions. "
                + "Pass independent focused questions in queries. Inspect evidence and reformulate missing subquestions "
                + "in later calls if needed. Returns sources and remaining retrieval budgets.";
    }

    @Override
    public String inputSchema() {
        return """
                {"type":"object","properties":{"queries":{"type":"array","minItems":1,"maxItems":12,
                "items":{"type":"string","minLength":1,"maxLength":2000},
                "description":"Focused retrieval questions generated from the user's request"}},
                "required":["queries"],"additionalProperties":false}
                """;
    }

    /** Restore consumed budgets from durable observations when an execution resumes after approval. */
    public synchronized void restoreBudget(List<io.aigoodle.agent.api.AgentStep> steps) {
        for (var step : steps) {
            if (step.getObservation() == null) continue;
            try {
                var result = io.aigoodle.common.util.JsonUtils.parseMap(step.getObservation());
                if (result == null || !NAME.equals(result.get("tool"))) continue;
                if (result.get("remainingRounds") instanceof Number remaining)
                    rounds = Math.max(rounds, config.maxRounds() - Math.max(0, remaining.intValue()));
                if (result.get("remainingQueries") instanceof Number remaining)
                    usedQueries = Math.max(usedQueries, config.maxQueries() - Math.max(0, remaining.intValue()));
            } catch (RuntimeException ignored) {
                /* Other tools may return plain text. */
            }
        }
    }

    @Override
    public synchronized Object execute(Map<String, Object> args) {
        if (!Objects.equals(tenant, UserContextHolder.currentTenantId())) {
            throw new SecurityException("Knowledge retrieval tenant mismatch");
        }
        if (args == null
                || args.size() != 1
                || !(args.get("queries") instanceof List<?> raw)
                || raw.isEmpty()
                || raw.size() > 12) {
            throw new IllegalArgumentException("queries must be a non-empty array of questions");
        }
        List<String> queries = new ArrayList<>();
        for (Object value : raw) {
            if (!(value instanceof String query) || query.isBlank() || query.length() > 2000) {
                throw new IllegalArgumentException("Each retrieval question must contain 1–2000 characters");
            }
            if (!queries.contains(query.trim())) queries.add(query.trim());
        }
        long newQueries =
                queries.stream().filter(query -> !cache.containsKey(query)).count();
        if (newQueries > 0 && (rounds >= config.maxRounds() || usedQueries + newQueries > config.maxQueries())) {
            return Map.of(
                    "error",
                    "Retrieval budget exhausted; answer with available evidence and state any gaps.",
                    "remainingRounds",
                    Math.max(0, config.maxRounds() - rounds),
                    "remainingQueries",
                    Math.max(0, config.maxQueries() - usedQueries));
        }
        if (newQueries > 0) {
            rounds++;
            usedQueries += (int) newQueries;
        }
        var defaults = RagPolicy.defaults();
        var policy = new RagPolicy(
                defaults.queryPlanning(),
                defaults.retrieval(),
                defaults.fusion(),
                new RagPolicy.Rerank(false, null, null, 30, config.topK(), java.time.Duration.ofSeconds(5), true),
                defaults.context(),
                new RagPolicy.Budget(1, 1, 0, 100, config.topK(), java.time.Duration.ofSeconds(15)));
        Map<String, Map<String, Object>> evidence = new LinkedHashMap<>();
        List<Map<String, String>> failures = new ArrayList<>();
        int remainingCharacters = 12000;
        for (String query : queries) {
            if (Thread.currentThread().isInterrupted())
                throw new IllegalStateException("Knowledge retrieval cancelled");
            if (!cache.containsKey(query)) {
                // Failed attempts consume the query budget too, preventing unbounded retries.
                cache.put(query, null);
                try {
                    cache.put(query, pipeline.retrieve(RagRequest.forAgent(tenant, datasets, query, policy)));
                } catch (RuntimeException exception) {
                    failures.add(
                            Map.of("query", query, "error", "Knowledge retrieval failed: " + exception.getMessage()));
                    continue;
                }
            }
            RagResult result = cache.get(query);
            if (result == null) {
                failures.add(Map.of(
                        "query", query, "error", "A previous retrieval attempt failed; reformulate the question."));
                continue;
            }
            for (var item : result.evidence()) {
                String key = item.datasetId() + "/" + item.documentId() + "/";
                if ("parent".equals(item.metadata().get("contextSource"))
                        && item.metadata().get("parentIndex") != null)
                    key += "parent/" + item.metadata().get("parentIndex");
                else key += "segment/" + item.segmentId();
                if (evidence.containsKey(key) || evidence.size() >= 20 || remainingCharacters <= 0) continue;
                String content = item.context() == null || item.context().isBlank() ? item.content() : item.context();
                if (content == null) content = "";
                content = content.substring(0, Math.min(content.length(), Math.min(2000, remainingCharacters)));
                remainingCharacters -= content.length();
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("datasetId", item.datasetId());
                entry.put("documentId", item.documentId());
                entry.put("segmentId", item.segmentId());
                entry.put("content", content);
                if (item.position() != null) entry.put("position", item.position());
                for (String field : List.of("indexVersionId", "documentName", "page", "heading", "matchedSegmentIds")) {
                    if (item.metadata().get(field) != null)
                        entry.put(field, item.metadata().get(field));
                }
                entry.put("score", item.retrievalScore());
                if (item.fusionScore() != null) entry.put("fusionScore", item.fusionScore());
                if (item.rerankScore() != null) entry.put("rerankScore", item.rerankScore());
                entry.put("query", query);
                evidence.put(key, entry);
            }
        }
        return Map.of(
                "tool",
                NAME,
                "queries",
                queries,
                "evidence",
                List.copyOf(evidence.values()),
                "failures",
                failures,
                "remainingRounds",
                config.maxRounds() - rounds,
                "remainingQueries",
                config.maxQueries() - usedQueries);
    }
}
