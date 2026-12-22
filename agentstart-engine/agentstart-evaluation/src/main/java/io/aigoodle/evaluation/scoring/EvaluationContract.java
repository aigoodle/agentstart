package io.aigoodle.evaluation.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Preflight checks run before any target or external model is called. */
final class EvaluationContract {
    static final int MAX_PRIOR_TURNS = 8;
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final List<String> LIST_RULES = List.of(
            "answerContains",
            "answerExcludes",
            "requiredNodeKeys",
            "forbiddenNodeKeys",
            "requiredTools",
            "forbiddenTools");
    private static final Set<String> APP_RULES = Set.of(
            "status",
            "priorTurns",
            "answerEquals",
            "referenceAnswer",
            "outputEquals",
            "outputTolerance",
            "outputSchema",
            "maxLatencyMs",
            "toolArguments",
            "toolCounts",
            "branchHandles",
            "requireCitation");
    private static final Set<String> RATES =
            Set.of("minRecallAtK", "minPassRate", "maxPassRateDrop", "maxRecallDrop", "caseRecallThreshold");

    private EvaluationContract() {}

    static void validateRules(JsonNode rules) {
        if (rules == null || rules.isMissingNode() || rules.isNull()) return;
        require(rules.isObject(), "rules 应为对象");
        rules.fields().forEachRemaining(entry -> {
            String name = entry.getKey();
            JsonNode value = entry.getValue();
            if (RATES.contains(name)) {
                require(value.isNumber() && value.asDouble() >= 0 && value.asDouble() <= 1, name + " 需在 0 至 1 之间");
            } else if ("minCases".equals(name) || "maxLatencyMs".equals(name)) {
                positiveInteger(value, name);
            } else throw new IllegalArgumentException("不支持的评测规则 " + name);
        });
    }

    static void validate(JsonNode testCase) {
        require(testCase != null && testCase.isObject(), "用例应为对象");
        require(text(testCase.path("caseKey")), "缺少 caseKey");
        JsonNode input = testCase.path("input");
        require(input.isObject(), "缺少 input 对象");
        if (input.has("query")) require(input.get("query").isTextual(), "input.query 应为字符串");
        JsonNode turns = input.path("turns");
        if (input.has("turns")) {
            require(
                    turns.isArray() && !turns.isEmpty() && turns.size() <= MAX_PRIOR_TURNS,
                    "input.turns 应包含 1 至 " + MAX_PRIOR_TURNS + " 个先行问题");
            for (JsonNode question : turns) require(text(question), "input.turns 中的问题应为非空字符串");
            require(text(input.path("query")), "多轮用例需提供非空的最终问题 input.query");
        }
        if (input.has("variables")) require(input.get("variables").isObject(), "input.variables 应为对象");
        if (testCase.has("tags")) strings(testCase.get("tags"), "tags");
        JsonNode expected = testCase.path("expected");
        require(
                expected.isObject() && (expected.has("app") || expected.has("retrieval")),
                "缺少 expected.app 或 expected.retrieval");
        if (expected.has("retrieval")) {
            JsonNode retrieval = expected.get("retrieval");
            String mode = retrieval.path("mode").asText();
            require(
                    Set.of("ANSWERABLE", "UNANSWERABLE", "NOT_APPLICABLE").contains(mode),
                    "expected.retrieval.mode 无效");
            if (retrieval.has("evidenceIds")) strings(retrieval.get("evidenceIds"), "evidenceIds");
            boolean labelled = !retrieval.path("evidenceIds").isEmpty();
            require(labelled == mode.equals("ANSWERABLE"), "有答案题需标注证据，其他题不填证据");
            if (retrieval.has("nodeKey")) require(text(retrieval.get("nodeKey")), "nodeKey 不能为空");
        }
        if (expected.has("app")) validateApp(expected.get("app"), turns.size());
    }

    private static void validateApp(JsonNode app, int turnCount) {
        require(app.isObject(), "expected.app 应为对象");
        if (app.has("priorTurns")) {
            JsonNode assertions = app.get("priorTurns");
            require(
                    turnCount > 0 && assertions.isArray() && assertions.size() == turnCount,
                    "expected.app.priorTurns 应为与 input.turns 等长的数组，不允许嵌套");
            for (int i = 0; i < turnCount; i++) {
                try {
                    validateApp(assertions.get(i), 0);
                } catch (IllegalArgumentException ex) {
                    throw new IllegalArgumentException("先行第 " + (i + 1) + " 轮 · " + ex.getMessage(), ex);
                }
            }
        }
        app.fieldNames()
                .forEachRemaining(
                        name -> require(LIST_RULES.contains(name) || APP_RULES.contains(name), "不支持的应用断言 " + name));
        for (String key : LIST_RULES) if (app.has(key)) strings(app.get(key), key);
        for (String key : List.of("answerEquals", "referenceAnswer")) {
            if (app.has(key)) require(app.get(key).isTextual(), key + " 应为字符串");
        }
        if (app.has("status")) require(text(app.get("status")), "status 不能为空");
        if (app.has("maxLatencyMs")) positiveInteger(app.get("maxLatencyMs"), "maxLatencyMs");
        if (app.has("requireCitation")) require(app.get("requireCitation").isBoolean(), "requireCitation 应为布尔值");
        if (app.has("outputEquals")) pointers(app.get("outputEquals"), "outputEquals");
        if (app.has("outputTolerance")) {
            pointers(app.get("outputTolerance"), "outputTolerance");
            app.get("outputTolerance").fields().forEachRemaining(entry -> {
                JsonNode value = entry.getValue();
                require(
                        value.isNumber()
                                && Double.isFinite(value.asDouble())
                                && value.asDouble() >= 0
                                && app.path("outputEquals").path(entry.getKey()).isNumber(),
                        "outputTolerance 需要对应的数值预期与非负容差");
            });
        }
        for (String key : List.of("branchHandles", "toolCounts", "toolArguments")) {
            if (!app.has(key)) continue;
            require(app.path(key).isObject(), key + " 应为对象");
            app.path(key).fields().forEachRemaining(entry -> {
                require(!entry.getKey().isBlank(), key + " 的键不能为空");
                JsonNode value = entry.getValue();
                switch (key) {
                    case "branchHandles" -> require(text(value), "分支名不能为空");
                    case "toolCounts" -> require(
                            value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= 0, "工具次数应为非负整数");
                    case "toolArguments" -> {
                        pointers(value, "toolArguments");
                        require(!value.isEmpty(), "toolArguments 需要指定预期参数");
                    }
                }
            });
        }
        if (app.has("outputSchema")) {
            JsonNode schema = app.get("outputSchema");
            require(schema.isObject() && !schema.isEmpty(), "outputSchema 应为非空对象");
            try {
                inlineOnly(schema);
                Schema meta = SCHEMAS.getSchema(SchemaLocation.of(SpecificationVersion.DRAFT_2020_12.getDialectId()));
                require(meta.validate(schema.toString(), InputFormat.JSON).isEmpty(), "outputSchema 不符合 JSON Schema");
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException("outputSchema 不符合 JSON Schema 2020-12", ex);
            }
        }
    }

    private static void inlineOnly(JsonNode node) {
        if (node.isObject())
            node.fieldNames()
                    .forEachRemaining(key -> require(
                            !Set.of(
                                            "$schema",
                                            "$id",
                                            "$ref",
                                            "$dynamicRef",
                                            "$recursiveRef",
                                            "pattern",
                                            "patternProperties")
                                    .contains(key),
                            "outputSchema 只支持内联定义，不允许引用或正则表达式"));
        node.forEach(EvaluationContract::inlineOnly);
    }

    static Schema compile(JsonNode schema) {
        inlineOnly(schema);
        return SCHEMAS.getSchema(schema.toString(), InputFormat.JSON);
    }

    private static void pointers(JsonNode map, String name) {
        require(map.isObject(), name + " 应为对象");
        map.fieldNames()
                .forEachRemaining(key -> require(
                        (key.isEmpty() || key.startsWith("/"))
                                && !key.replace("~0", "").replace("~1", "").contains("~"),
                        name + " 应使用 JSON Pointer"));
    }

    private static void strings(JsonNode list, String name) {
        require(list.isArray(), name + " 应为数组");
        Set<String> seen = new HashSet<>();
        list.forEach(v -> require(text(v) && seen.add(v.asText()), name + " 应为非空且不重复的字符串"));
    }

    private static void positiveInteger(JsonNode value, String name) {
        require(value.isIntegralNumber() && value.canConvertToInt() && value.asInt() > 0, name + " 需为正整数");
    }

    static boolean text(JsonNode value) {
        return value.isTextual() && !value.asText().isBlank();
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalArgumentException(reason);
    }
}
