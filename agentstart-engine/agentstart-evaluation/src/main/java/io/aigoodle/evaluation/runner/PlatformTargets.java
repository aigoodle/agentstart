package io.aigoodle.evaluation.runner;

import static io.aigoodle.common.util.JsonUtils.mapper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AgentService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.enums.ModelType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Targets receive business input, never labels or reference answers. Snapshots contain private
 * definitions and must remain server-side. Only contract() is intended for the browser.
 */
public class PlatformTargets {
    private final AgentService apps;
    private final KnowledgeTarget knowledge;
    private final WorkflowTarget workflow;
    private final AgentTarget agent;

    PlatformTargets(AgentService apps, KnowledgeTarget knowledge, WorkflowTarget workflow, AgentTarget agent) {
        this.apps = apps;
        this.knowledge = knowledge;
        this.workflow = workflow;
        this.agent = agent;
    }

    public void checkAccess(String tenantId, JsonNode plan) {
        authorize(tenantId, plan);
        for (JsonNode datasetId : plan.path("pinnedDatasets")) {
            knowledge.require(tenantId, datasetId.asText());
        }
    }

    private AppEntity authorize(String tenant, JsonNode plan) {
        if (tenant == null || tenant.isBlank() || !tenant.equals(UserContextHolder.currentTenantId()))
            throw new SecurityException("评测租户不匹配");
        String type = required(plan, "targetType");
        if ("OFFLINE".equals(type)) return null;
        if ("RAG".equals(type)) {
            knowledge.require(tenant, required(plan, "datasetId"));
            return null;
        }
        if (!Set.of("WORKFLOW", "CHATFLOW", "AGENT").contains(type)) throw new IllegalArgumentException("未知评测目标");
        if (apps == null) throw new IllegalStateException("当前服务未启用应用模块");
        AppEntity app = apps.require(tenant, required(plan, "appId"));
        if (!Objects.equals(app.getTenantId(), tenant)) throw new SecurityException("应用租户不匹配");
        if (!type.equalsIgnoreCase(app.getMode())) throw new IllegalArgumentException("评测类型与应用模式不匹配");
        apps.requireWritable(app);
        return app;
    }

    public ObjectNode prepare(String tenantId, JsonNode plan) {
        var app = authorize(tenantId, plan);
        String type = required(plan, "targetType");
        ObjectNode snapshot =
                mapper().createObjectNode().put("tenantId", tenantId).put("targetType", type);
        for (String key : List.of(
                "datasetId",
                "appId",
                "targetVersionId",
                "topK",
                "timeoutSeconds",
                "mocks",
                "retrievalNodeId",
                "datasetIds")) {
            if (plan.hasNonNull(key)) snapshot.set(key, plan.get(key).deepCopy());
        }
        if (snapshot.has("mocks") && !snapshot.get("mocks").isObject())
            throw new IllegalArgumentException("mocks 必须为对象");
        snapshot.putObject("indexes");
        switch (type) {
            case "RAG" -> knowledge.prepare(tenantId, plan, snapshot);
            case "AGENT" -> agent.prepare(tenantId, app, snapshot);
            case "WORKFLOW", "CHATFLOW" -> workflow.prepare(tenantId, snapshot);
            default -> throw new IllegalArgumentException("不支持的执行目标");
        }
        return snapshot;
    }

    public JsonNode contract(JsonNode snapshot) {
        return snapshot.path("contract").isObject()
                ? snapshot.path("contract").deepCopy()
                : mapper().createObjectNode();
    }

    public void validateEvidence(JsonNode snapshot, JsonNode expectedRetrieval) {
        if (!"OFFLINE".equals(snapshot.path("targetType").asText()))
            knowledge.validateEvidence(snapshot, expectedRetrieval);
    }

    public void validateInput(JsonNode snapshot, JsonNode input) {
        if (input == null || !input.isObject()) throw new IllegalArgumentException("input 必须为对象");
        String type = snapshot.path("targetType").asText();
        if (input.has("variables") && !input.path("variables").isObject())
            throw new IllegalArgumentException("variables 必须为对象");
        if (input.has("query") && !input.path("query").isTextual()) throw new IllegalArgumentException("query 必须为字符串");
        if (input.has("metadataFilter") && !input.path("metadataFilter").isObject())
            throw new IllegalArgumentException("metadataFilter 必须为对象");
        JsonNode variables = input.path("variables");
        validateBusinessKeys(variables);
        // StartNodeExecutor also promotes data and declared parameters to top-level values.
        validateBusinessKeys(variables.path("data"));
        validateBusinessKeys(variables.path("parameters"));
        validateBusinessKeys(variables.at("/data/parameters"));
        if (input.has("messages")) {
            if (!input.path("messages").isArray() || input.path("messages").size() > 100)
                throw new IllegalArgumentException("messages 应为至多 100 条历史消息");
            if (!input.path("messages").isEmpty()
                    && !Set.of("CHATFLOW", "AGENT").contains(type))
                throw new IllegalArgumentException("仅 Chatflow 和 Agent 支持历史消息");
            for (JsonNode message : input.path("messages")) {
                if (!Set.of("user", "assistant").contains(message.path("role").asText()))
                    throw new IllegalArgumentException("历史消息角色应为 user 或 assistant");
                required(message, "content");
            }
        }
        if (!"WORKFLOW".equals(type)) required(effectiveInput(input), "query");
        if (snapshot.has("graph")) workflow.validateInput(snapshot, effectiveInput(input));
    }

    private static void validateBusinessKeys(JsonNode variables) {
        variables.fieldNames().forEachRemaining(key -> {
            if (key.startsWith("_")
                    || key.contains(".")
                    || Set.of(
                                    "sys",
                                    "tenantId",
                                    "userId",
                                    "appId",
                                    "conversation_id",
                                    "tenant_id",
                                    "user_id",
                                    "conversationId",
                                    "workflow_id",
                                    "app_id")
                            .contains(key)) throw new IllegalArgumentException("禁止覆盖运行上下文变量 " + key);
        });
    }

    public ObjectNode execute(String tenantId, JsonNode snapshot, JsonNode input, String itemId) {
        if (!Objects.equals(snapshot.path("tenantId").asText(), tenantId)) throw new SecurityException("目标快照租户不匹配");
        checkAccess(tenantId, snapshot);
        validateInput(snapshot, input);
        String conversation = "eval-" + itemId;
        long start = System.nanoTime();
        var result =
                switch (required(snapshot, "targetType")) {
                    case "RAG" -> knowledge.execute(
                            tenantId,
                            snapshot,
                            effectiveInput(input).path("query").asText(),
                            input.path("metadataFilter"));
                    case "WORKFLOW", "CHATFLOW" -> workflow.execute(tenantId, snapshot, input, conversation, itemId);
                    case "AGENT" -> agent.execute(tenantId, snapshot, input, conversation);
                    default -> throw new IllegalArgumentException("不支持的执行目标");
                };
        return result.put("latencyMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    static ObjectNode effectiveInput(JsonNode input) {
        ObjectNode values = input.path("variables").isObject()
                ? ((ObjectNode) input.path("variables")).deepCopy()
                : mapper().createObjectNode();
        if (!values.hasNonNull("query") && input.hasNonNull("query")) values.set("query", input.get("query"));
        return values;
    }

    static String required(JsonNode object, String key) {
        if (!object.path(key).isTextual() || object.path(key).asText().isBlank())
            throw new IllegalArgumentException(key + " 不能为空");
        return object.path(key).asText();
    }

    static void pinModel(ObjectNode snapshot, String key, ModelEntity model) {
        snapshot.withObject("/models")
                .set(key, modelIdentity(required(snapshot, "tenantId"), model, ModelType.LLM, key));
    }

    static ObjectNode modelIdentity(String tenant, ModelEntity model, ModelType type, String key) {
        if (model == null || model.getModelType() != type || !Boolean.TRUE.equals(model.getEnabled()))
            throw new IllegalArgumentException("未配置可用的 " + type + " 模型 " + key);
        if (!Objects.equals(tenant, model.getTenantId())) throw new SecurityException("模型租户不匹配");
        // A provider-only model may be materialized on first use. Its generated row id and timestamp
        // are not part of the model settings and must not invalidate an unchanged run.
        var identity = mapper().createObjectNode();
        identity.put("provider", model.getProviderName())
                .put("model", model.getModelName())
                .put("credentialId", model.getCredentialId());
        if (model.getEncryptedConfig() != null) {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256")
                        .digest(model.getEncryptedConfig().getBytes(StandardCharsets.UTF_8));
                identity.put("configHash", HexFormat.of().formatHex(digest));
            } catch (NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
        }
        return identity;
    }
}
