package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.evaluation.runner.PlatformTargets;
import io.aigoodle.evaluation.scoring.EvaluationScoring;
import java.util.*;

/** Resolves authorized inputs and fingerprints before any billable execution. */
final class EvaluationPlan {
    private final EvaluationSets sets;
    final PlatformTargets targets;
    final EvaluationScoring scoring;
    final EvaluationJudge judge;

    EvaluationPlan(EvaluationSets sets, PlatformTargets targets, EvaluationScoring scoring, EvaluationJudge judge) {
        this.sets = sets;
        this.targets = targets;
        this.scoring = scoring;
        this.judge = judge;
    }

    record Prepared(
            ObjectNode plan, ObjectNode snapshot, List<JsonNode> cases, String hash, String targetHash, int calls) {
        int count() {
            return cases.size() * plan.path("repeats").asInt();
        }
    }

    ObjectNode preview(Prepared prepared) {
        var plan = prepared.plan();
        var result = object().put("planHash", prepared.hash())
                .put("plannedCount", prepared.count())
                .put("estimatedCalls", prepared.calls())
                .put("chargeable", prepared.calls() > 0);
        var warnings = result.putArray("warnings");
        if (offline(plan)) warnings.add("仅对导入的观测记录判分，不执行目标。");
        else warnings.add("将调用实际检索或应用引擎，可能产生费用。调用预算按目标执行及裁判次数计算，不包含目标内部的模型调用次数。");
        if (plan.hasNonNull("judge")) warnings.add("每条结果还会发送到选定的裁判模型，可能产生额外费用。");
        if (!plan.path("mocks").isEmpty()) warnings.add("已使用模拟节点或工具结果。");
        if (!offline(plan)) result.set("contract", targets.contract(prepared.snapshot()));
        result.set("exampleInput", prepared.cases().getFirst().path("input"));
        return result;
    }

    Prepared prepare(ObjectNode request) {
        actor();
        checkInput(request);
        var plan = request.deepCopy();
        plan.remove(List.of(
                "planHash",
                "requestId",
                "judgeHash",
                "setHash",
                "environmentHash",
                "scoringVersion",
                "pinnedDatasets",
                "effectivePolicy"));
        plan.put("name", required(plan, "name", 160));
        plan.put("versionId", required(plan, "versionId", 64));
        plan.put("targetType", required(plan, "targetType", 20));
        plan.put("topK", number(plan, "topK", 5, 1, 100));
        plan.put("timeoutSeconds", number(plan, "timeoutSeconds", 120, 1, 600));
        plan.put("repeats", number(plan, "repeats", 1, 1, 10));
        plan.put("maxCalls", number(plan, "maxCalls", 1000, 0, 10000));
        plan.put("scoringVersion", "retrieval.v2/app.v1");
        for (String k :
                List.of("mocks", "rules", "inputMap", "nodeMap", "evidenceMap", "judge", "baselineId", "policy")) {
            if (!plan.hasNonNull(k)) plan.remove(k);
        }
        if (plan.path("baselineId").asText().isBlank()) plan.remove("baselineId");
        for (String key : List.of("mocks", "inputMap", "nodeMap", "evidenceMap")) {
            if (plan.path(key).isObject() && plan.path(key).isEmpty()) plan.remove(key);
        }
        if (!offline(plan)) plan.remove("observations");
        if (plan.has("datasetIds")) {
            require(plan.path("datasetIds").isArray() && plan.path("datasetIds").size() <= 50, "动态知识库许可表最多 50 项");
            for (var ds : plan.path("datasetIds"))
                require(ds.isTextual() && !ds.asText().isBlank(), "知识库标识不能为空");
        }
        var metadata = plan.deepCopy();
        metadata.remove("observations");
        require(metadata.toString().length() <= 128000, "实验配置过大，请缩减模拟数据");
        validateSettings(plan);
        ObjectNode version = sets.version(plan.path("versionId").asText());
        plan.put("setHash", version.path("hash").asText());
        var snapshot = snapshot(plan);
        if (snapshot.has("indexes")) {
            plan.put("environmentHash", hash(snapshot.path("indexes")));
            var ids = new TreeSet<String>();
            snapshot.path("indexes").fieldNames().forEachRemaining(ids::add);
            var pinned = plan.putArray("pinnedDatasets");
            ids.forEach(pinned::add);
        }
        if (snapshot.has("policy")) plan.set("effectivePolicy", scrub(snapshot.get("policy")));
        List<JsonNode> cases = new ArrayList<>();
        int priorCalls = 0;
        for (JsonNode row : version.path("cases")) {
            if ("RAG".equals(plan.path("targetType").asText())
                    && !Set.of("ANSWERABLE", "UNANSWERABLE")
                            .contains(row.at("/expected/retrieval/mode").asText())) continue;
            try {
                var c = mapCase(plan, row);
                scoring.validate(c);
                EvaluationConversation.validate(targets, plan, snapshot, c.path("input"));
                priorCalls += c.at("/input/turns").size();
                if (offline(plan)) {
                    JsonNode record =
                            plan.path("observations").path(c.path("caseKey").asText());
                    int repeats = plan.path("repeats").asInt();
                    if (record.isArray()) {
                        require(record.size() == repeats, "每条离线记录的数量应与重复次数相等");
                        for (var trial : record) validateOffline(trial);
                    } else {
                        require(repeats == 1, "离线重复实验需为每一轮单独提供实际记录");
                        validateOffline(record);
                    }
                } else {
                    targets.validateInput(snapshot, c.path("input"));
                    targets.validateEvidence(snapshot, c.at("/expected/retrieval"));
                    validateNodeKeys(plan, snapshot, c);
                }
                cases.add(c);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(row.path("caseKey").asText() + " · " + ex.getMessage());
            }
        }
        int total = cases.size() * plan.path("repeats").asInt();
        require(total > 0 && total <= 5000, "没有适用的评测用例或总执行次数超过 5000");
        require(
                cases.stream().mapToLong(c -> c.toString().length()).sum()
                                * plan.path("repeats").asInt()
                        <= 8_000_000L,
                "所有轮次的用例总量过大，请拆分实验");
        int calls =
                (offline(plan) ? 0 : total + priorCalls * plan.path("repeats").asInt())
                        + (plan.hasNonNull("judge") ? total : 0);
        require(calls <= plan.path("maxCalls").asInt(), "预计执行 " + calls + " 次，超过本次调用预算");
        String targetHash = hash(snapshot);
        return new Prepared(
                plan,
                snapshot,
                cases,
                hash(object().put("targetHash", targetHash).set("plan", plan)),
                targetHash,
                calls);
    }

    private static void validateOffline(JsonNode record) {
        require(
                record.isObject()
                        && record.path("status").isTextual()
                        && !record.path("status").asText().isBlank(),
                "缺少离线观测记录或 status");
    }

    private static void validateNodeKeys(JsonNode plan, JsonNode snapshot, JsonNode c) {
        JsonNode nodes = snapshot.at("/contract/nodes");
        if (!nodes.isArray()) return;
        Map<String, String> ids = new HashMap<>();
        for (var node : nodes)
            ids.put(node.path("nodeId").asText(), node.path("nodeType").asText());
        JsonNode app = c.at("/expected/app");
        validateAppNodes(app, ids);
        for (var prior : app.path("priorTurns")) validateAppNodes(prior, ids);
        String selector = c.at("/expected/retrieval/nodeKey")
                .asText(plan.path("retrievalNodeId").asText(""));
        if (!selector.isBlank()) require("KNOWLEDGE_RETRIEVAL".equals(ids.get(selector)), "未找到检索节点 " + selector);
    }

    private static void validateAppNodes(JsonNode app, Map<String, String> ids) {
        for (String key : List.of("requiredNodeKeys", "forbiddenNodeKeys")) {
            for (JsonNode id : app.path(key))
                require(ids.containsKey(id.asText()), "未找到" + key + " 对应的节点 " + id.asText());
        }
        app.path("branchHandles").fieldNames().forEachRemaining(id -> require(ids.containsKey(id), "未找到分支节点 " + id));
    }

    void validateSettings(ObjectNode plan) {
        scoring.validateRules(plan.get("rules"));
        if (plan.path("rules").isObject() && plan.path("rules").isEmpty()) plan.remove("rules");
        plan.put("judgeHash", judge.fingerprint(plan.get("judge")));
        for (String key : List.of("inputMap", "nodeMap", "evidenceMap")) {
            if (plan.has(key)) {
                require(plan.path(key).isObject(), key + " 应为对象");
                var used = new HashSet<String>();
                plan.path(key).fields().forEachRemaining(e -> {
                    require(
                            !e.getKey().isBlank()
                                    && e.getValue().isTextual()
                                    && !e.getValue().asText().isBlank(),
                            key + " 映射必须是非空字符串");
                    require(key.equals("inputMap") || used.add(e.getValue().asText()), key + " 映射目标不能重复");
                });
            }
        }
    }

    static boolean offline(JsonNode plan) {
        return "OFFLINE".equals(plan.path("targetType").asText());
    }

    ObjectNode snapshot(JsonNode plan) {
        return offline(plan) ? object().put("targetType", "OFFLINE") : targets.prepare(tenant(), plan);
    }

    void verify(JsonNode plan, String targetHash) {
        require(targetHash.equals(hash(snapshot(plan))), "目标定义或知识库版本已变化，请重新预检");
        require(plan.path("judgeHash").asText().equals(judge.fingerprint(plan.get("judge"))), "裁判模型已变化，请重新预检");
    }

    static void comparable(JsonNode a, JsonNode b) {
        for (String field : List.of(
                "versionId",
                "setHash",
                "targetType",
                "topK",
                "repeats",
                "rules",
                "judge",
                "judgeHash",
                "mocks",
                "appId",
                "datasetId",
                "environmentHash",
                "timeoutSeconds",
                "scoringVersion",
                "inputMap",
                "evidenceMap")) {
            require(Objects.equals(a.get(field), b.get(field)), "比较条件不同，请使用一致的 " + field);
        }
    }

    static ObjectNode mapCase(JsonNode plan, JsonNode row) {
        ObjectNode c = (ObjectNode) row.deepCopy();
        if (plan.has("inputMap")) {
            var input = (ObjectNode) c.path("input");
            ObjectNode variables = object();
            plan.get("inputMap").fields().forEachRemaining(e -> {
                String from = e.getValue().asText();
                JsonNode value = "query".equals(from)
                        ? input.get("query")
                        : input.path("variables").get(from);
                require(value != null, "输入映射找不到 " + from);
                variables.set(e.getKey(), value);
            });
            input.set("variables", variables);
        }
        if (plan.has("evidenceMap")) remapList(c.at("/expected/retrieval"), "evidenceIds", plan.path("evidenceMap"));
        if (plan.has("nodeMap")) {
            JsonNode nodes = plan.get("nodeMap");
            var app = c.at("/expected/app");
            remapApp(app, nodes);
            for (var prior : app.path("priorTurns")) remapApp(prior, nodes);
            var ret = c.at("/expected/retrieval");
            if (ret.has("nodeKey")) {
                String key = ret.get("nodeKey").asText();
                ((ObjectNode) ret).put("nodeKey", nodes.path(key).asText(key));
            }
        }
        return c;
    }

    private static void remapApp(JsonNode app, JsonNode nodes) {
        for (String k : List.of("requiredNodeKeys", "forbiddenNodeKeys")) remapList(app, k, nodes);
        if (app.has("branchHandles")) {
            ObjectNode handles = object();
            app.get("branchHandles")
                    .fields()
                    .forEachRemaining(e -> handles.set(nodes.path(e.getKey()).asText(e.getKey()), e.getValue()));
            require(handles.size() == app.get("branchHandles").size(), "分支节点映射冲突");
            ((ObjectNode) app).set("branchHandles", handles);
        }
    }

    private static void remapList(JsonNode obj, String key, JsonNode mapping) {
        if (!obj.has(key)) return;
        var values = array();
        for (var v : obj.get(key)) values.add(mapping.path(v.asText()).asText(v.asText()));
        ((ObjectNode) obj).set(key, values);
    }
}
