package io.aigoodle.evaluation.runner;

import static io.aigoodle.common.util.JsonUtils.mapper;
import static io.aigoodle.evaluation.runner.PlatformTargets.required;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.VectorStoreManager;
import io.aigoodle.knowledge.rag.DefaultRagPipeline;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.spi.RagPipeline;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

/** Knowledge ownership, reproducible corpus identity and standalone pipeline execution. */
record KnowledgeTarget(
        DatasetService datasets,
        KnowledgeService service,
        VectorStoreManager stores,
        RagPipeline pipeline,
        ModelService models,
        JdbcTemplate jdbc) {
    DatasetEntity require(String tenant, String id) {
        if (datasets == null) throw new IllegalStateException("当前服务未启用知识库");
        var dataset = datasets.require(tenant, id);
        if (!Objects.equals(tenant, dataset.getTenantId())) throw new SecurityException("知识库租户不匹配");
        return dataset;
    }

    void prepare(String tenant, JsonNode plan, ObjectNode snapshot) {
        var dataset = require(tenant, required(plan, "datasetId"));
        if (pipeline == null) throw new IllegalStateException("未启用 RAG 检索");
        RagPolicy policy = plan.hasNonNull("policy")
                ? JsonUtils.convert(plan.path("policy"), RagPolicy.class)
                : datasets.retrievalConfig(dataset).getRagPolicy();
        if (policy == null) policy = RagPolicy.defaults();
        int k = plan.path("topK").asInt(5);
        if (policy.retrieval() == null
                || policy.rerank() == null
                || policy.budget() == null
                || policy.queryPlanning() == null
                || policy.fusion() == null
                || policy.context() == null
                || policy.queryPlanning().strategy() == null
                || policy.fusion().method() == null
                || policy.retrieval().channels() == null
                || policy.retrieval().channels().isEmpty()
                || policy.retrieval().channels().stream().anyMatch(Objects::isNull))
            throw new IllegalArgumentException("RAG 检索策略不完整");
        if (k < 1
                || k > policy.rerank().topN()
                || k > policy.budget().maxEvidenceItems()
                || (policy.queryPlanning().strategy() == RagPolicy.QueryStrategy.DIRECT
                        && policy.retrieval().channels().size() == 1
                        && k > policy.retrieval().candidateLimitPerQuery())
                || k > policy.budget().maxCandidates()
                || (policy.rerank().enabled() && k > policy.rerank().candidateLimit()))
            throw new IllegalArgumentException("评测 Top K 超出检索、重排或证据数量限制，请调小 K 或调整策略");
        if (policy.retrieval().candidateLimitPerQuery() < 1
                || policy.retrieval().candidateLimitPerQuery() > 1000
                || policy.queryPlanning().maxQueries() < 1
                || policy.queryPlanning().maxQueries() > 32
                || policy.budget().maxQueries() < 1) throw new IllegalArgumentException("RAG 候选数或查询数超出评测上限");
        if (pipeline instanceof DefaultRagPipeline standard) standard.validateConfiguration(policy);
        if (policy.queryPlanning().strategy() != RagPolicy.QueryStrategy.DIRECT)
            pinLanguageModel(
                    tenant, snapshot, "queryPlanning", policy.queryPlanning().modelId());
        if (policy.rerank().enabled()
                && "model".equalsIgnoreCase(policy.rerank().provider()))
            pinLanguageModel(tenant, snapshot, "rerank", policy.rerank().model());
        snapshot.set("policy", mapper().valueToTree(policy));
        pin(tenant, dataset.getId(), snapshot, policy.retrieval().channels().contains(RagPolicy.Channel.VECTOR));
    }

    private void pinLanguageModel(String tenant, ObjectNode snapshot, String key, String id) {
        if (models == null || id == null || id.isBlank()) throw new IllegalArgumentException("未配置模型 " + key);
        PlatformTargets.pinModel(snapshot, key, models.require(tenant, id));
    }

    void pin(String tenant, String datasetId, ObjectNode snapshot, boolean needsVector) {
        ObjectNode indexes = (ObjectNode) snapshot.path("indexes");
        if (indexes.has(datasetId)) return;
        var dataset = require(tenant, datasetId);
        if (needsVector) {
            if (stores == null || !stores.hasVectorIndex(dataset))
                throw new IllegalArgumentException("知识库未配置向量索引 " + datasetId);
            stores.requireSearchable(dataset);
        }
        var index = indexes.putObject(datasetId);
        if (needsVector) {
            if (models == null) throw new IllegalStateException("未启用向量模型服务");
            var embedding = models.require(tenant, dataset.getEmbeddingModelId());
            index.set(
                    "embeddingConfig",
                    PlatformTargets.modelIdentity(tenant, embedding, ModelType.TEXT_EMBEDDING, datasetId));
        } else if (models != null && dataset.getEmbeddingModelId() != null) {
            // The corpus fingerprint stays comparable when just the retrieval channels change.
            var embedding = models.get(tenant, dataset.getEmbeddingModelId());
            if (embedding != null
                    && Boolean.TRUE.equals(embedding.getEnabled())
                    && embedding.getModelType() == ModelType.TEXT_EMBEDDING)
                index.set(
                        "embeddingConfig",
                        PlatformTargets.modelIdentity(tenant, embedding, ModelType.TEXT_EMBEDDING, datasetId));
        }
        index.put("version", dataset.getActiveIndexVersionId());
        index.put("embedding", dataset.getEmbeddingModelId());
        index.put("engine", dataset.getVectorEngine());
        index.put("store", dataset.getVectorStore());
        index.put("retrievalConfig", dataset.getRetrievalConfigJson());
        index.put("processRule", dataset.getProcessRuleJson());
        index.put("contentHash", corpusHash(tenant, dataset));
    }

    private String corpusHash(String tenant, DatasetEntity dataset) {
        if (jdbc == null) throw new IllegalStateException("无法校验知识库版本，未启用评测数据源");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            // Ordered rows include legacy generations and in-place edits. The text itself stays out of the snapshot.
            String sql =
                    """
                    SELECT id, document_id, COALESCE(hash, content), updated_at
                    FROM goodle_document_segments
                    WHERE tenant_id=? AND dataset_id=? AND (enabled IS NULL OR enabled=TRUE)
                    AND COALESCE(index_version_id,'')=? ORDER BY id
                    """;
            int[] count = {0};
            jdbc.query(
                    sql,
                    (RowCallbackHandler) rs -> {
                        for (int col = 1; col <= 4; col++) {
                            digest.update(
                                    Objects.toString(rs.getString(col), "").getBytes(StandardCharsets.UTF_8));
                            digest.update((byte) 0);
                        }
                        count[0]++;
                    },
                    tenant,
                    dataset.getId(),
                    Objects.toString(dataset.getActiveIndexVersionId(), ""));
            if (count[0] == 0) throw new IllegalArgumentException("知识库无可用分块 " + dataset.getId());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    void validateEvidence(JsonNode snapshot, JsonNode expected) {
        JsonNode nodes = snapshot.path("retrievalNodes");
        String selected =
                expected.path("nodeKey").asText(snapshot.path("retrievalNodeId").asText(""));
        if (nodes.size() > 1
                && selected.isBlank()
                && List.of("ANSWERABLE", "UNANSWERABLE")
                        .contains(expected.path("mode").asText()))
            throw new IllegalArgumentException("应用含多个检索节点，请指定 nodeKey 或 retrievalNodeId");
        JsonNode node =
                selected.isBlank() && nodes.size() == 1 ? nodes.elements().next() : nodes.path(selected);
        if (nodes.isObject() && !selected.isBlank() && node.isMissingNode())
            throw new IllegalArgumentException("未找到预期检索节点 " + selected);
        if (node.isObject()
                && !expected.isMissingNode()
                && ("ANSWERABLE".equals(expected.path("mode").asText())
                        || "UNANSWERABLE".equals(expected.path("mode").asText()))
                && node.path("topK").asInt() < snapshot.path("topK").asInt(5))
            throw new IllegalArgumentException(
                    "评测 Top K 超出检索节点上限 " + node.path("topK").asInt());
        for (var id : expected.path("evidenceIds")) {
            boolean found = false;
            var indexes = snapshot.path("indexes").fields();
            while (indexes.hasNext() && !found) {
                var index = indexes.next();
                if (node.isObject() && !WorkflowTarget.contains(node.path("datasetIds"), index.getKey())) continue;
                String version = index.getValue().path("version").asText(null);
                Integer count = jdbc.queryForObject(
                        """
                        SELECT COUNT(*) FROM goodle_document_segments
                        WHERE tenant_id=? AND dataset_id=? AND id=? AND (enabled IS NULL OR enabled=TRUE)
                        AND COALESCE(index_version_id,'')=?
                        """,
                        Integer.class,
                        required(snapshot, "tenantId"),
                        index.getKey(),
                        id.asText(),
                        Objects.toString(version, ""));
                found = count != null && count > 0;
            }
            if (!found) throw new IllegalArgumentException("标注分块不属于目标活动索引或已停用 " + id.asText());
        }
    }

    ObjectNode execute(String tenant, JsonNode snapshot, String query, JsonNode filter) {
        String dataset = required(snapshot, "datasetId");
        RagPolicy policy = JsonUtils.convert(snapshot.path("policy"), RagPolicy.class);
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (filter.isObject()) metadata.putAll(JsonUtils.parseMap(filter.toString()));
        if (policy.retrieval().metadataFilter() != null)
            metadata.putAll(policy.retrieval().metadataFilter());
        var hits = pipeline.retrieve(new RagRequest(tenant, List.of(dataset), query, null, policy, metadata));
        var result = mapper().createObjectNode().put("status", "SUCCEEDED").put("query", query);
        ArrayNode ids = result.putArray("retrieved");
        ArrayNode evidence = result.putArray("evidence");
        for (var hit : hits.evidence()) {
            if (!dataset.equals(hit.datasetId())) throw new SecurityException("检索结果来自目标范围外");
            ids.add(hit.segmentId());
            evidence.addObject()
                    .put("datasetId", hit.datasetId())
                    .put("documentId", hit.documentId())
                    .put("segmentId", hit.segmentId())
                    .put("content", hit.content())
                    .put("context", hit.context())
                    .put("rank", ids.size())
                    .put("score", hit.retrievalScore())
                    .put("fusionScore", hit.fusionScore())
                    .put("rerankScore", hit.rerankScore());
        }
        result.set("queryPlan", mapper().valueToTree(hits.queryPlan()));
        result.set("stageLatencyMillis", mapper().valueToTree(hits.stageLatencyMillis()));
        return result;
    }
}
