package io.aigoodle.evaluation.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.InputFormat;
import io.aigoodle.common.util.JsonUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class ApplicationScoring {
    private ApplicationScoring() {}

    static void priorTurns(CaseScore score, int count, JsonNode app, JsonNode actual) {
        JsonNode observed = actual.path("priorTurns");
        int recorded = observed.isArray() ? observed.size() : 0;
        if (count == 0 && recorded == 0) return;
        if (recorded > count) score.check("priorTurns", "priorTurns", null, "先行轮次与输入不一致");
        for (int i = 0; i < Math.min(Math.max(count, recorded), EvaluationContract.MAX_PRIOR_TURNS); i++) {
            JsonNode reply = observed.path(i);
            JsonNode assertions = app.path("priorTurns").path(i);
            ObjectNode rules = JsonUtils.mapper().createObjectNode();
            if (assertions instanceof ObjectNode local) rules.setAll(local);
            // A local ban can extend the whole-dialogue policy, never replace it.
            for (String key : List.of("forbiddenNodeKeys", "forbiddenTools")) {
                if (!app.has(key)) continue;
                Set<JsonNode> forbidden = new LinkedHashSet<>();
                app.get(key).forEach(forbidden::add);
                assertions.path(key).forEach(forbidden::add);
                rules.putArray(key).addAll(forbidden);
            }
            score.priorTurn(i + 1, () -> evaluate(score, rules, reply));
        }
    }

    static void evaluate(CaseScore score, JsonNode app, JsonNode actual) {
        JsonNode status = actual.path("status");
        boolean statusMatches = app.has("status") ? app.get("status").equals(status) : successful(status);
        if (score.inPriorTurn()) statusMatches &= successful(status);
        score.check("status", "status", status.isTextual() ? statusMatches : null, "执行终态不符合预期");
        if (app.has("maxLatencyMs")) score.latency(app, actual);

        JsonNode answer = actual.path("answer");
        if (app.has("answerEquals")) {
            score.check(
                    "answerEquals",
                    "answer",
                    answer.isTextual() ? answer.equals(app.get("answerEquals")) : null,
                    "答复与预期不一致");
        }
        for (String rule : List.of("answerContains", "answerExcludes")) {
            boolean required = rule.equals("answerContains");
            for (JsonNode term : app.path(rule)) {
                score.check(
                        rule,
                        "answer",
                        answer.isTextual() ? answer.asText().contains(term.asText()) == required : null,
                        (required ? "缺少必需要点 " : "包含禁止内容 ") + term.asText());
            }
        }
        JsonNode outputs = actual.path("outputs");
        app.path("outputEquals").fields().forEachRemaining(entry -> {
            String pointer = entry.getKey();
            JsonNode expected = entry.getValue();
            JsonNode tolerance = app.path("outputTolerance").path(pointer);
            JsonNode value = outputs.at(pointer);
            boolean pass = tolerance.isNumber()
                    ? value.isNumber()
                            && value.decimalValue()
                                            .subtract(expected.decimalValue())
                                            .abs()
                                            .compareTo(tolerance.decimalValue())
                                    <= 0
                    : equal(value, expected);
            score.check(
                    "outputEquals",
                    pointer,
                    outputs.isMissingNode() ? null : pass,
                    value.isMissingNode() ? "缺少输出字段" : "输出值或类型与预期不一致");
        });
        if (app.has("outputSchema")) {
            Boolean pass = outputs.isMissingNode()
                    ? null
                    : EvaluationContract.compile(app.get("outputSchema"))
                            .validate(outputs.toString(), InputFormat.JSON)
                            .isEmpty();
            score.check("outputSchema", "outputs", pass, "输出不符合 JSON Schema");
        }
        if (app.path("requireCitation").asBoolean(false)) {
            JsonNode ids = actual.path("citedSegmentIds");
            Boolean cited = RetrievalScoring.validIds(ids) ? !ids.isEmpty() : null;
            if (cited != null && !score.inPriorTurn()) score.metrics.put("citationCoverage", cited ? 1 : 0);
            score.check("requireCitation", "citedSegmentIds", cited, "未提供需要的引用");
        }
        nodes(score, app, actual);
        tools(score, app, actual.path("toolAttempts"));
    }

    static boolean successful(JsonNode status) {
        return switch (status.asText()) {
            case "SUCCEEDED", "COMPLETED", "SUCCESS" -> true;
            default -> false;
        };
    }

    static void refusal(CaseScore score, JsonNode expected, JsonNode actual) {
        JsonNode decision = actual.path("outputs").path("decision");
        JsonNode signal = actual.has("refused") ? actual.get("refused") : actual.at("/outputs/refused");
        if (!signal.isBoolean() && !decision.isTextual()) return;
        boolean refused = signal.asBoolean(
                Set.of("UNKNOWN", "REFUSE", "REJECT", "NO_ANSWER").contains(decision.asText()));
        String mode = expected.path("retrieval").path("mode").asText();
        if ("ANSWERABLE".equals(mode)) score.metrics.put("falseRefusalRate", refused ? 1 : 0);
        if ("UNANSWERABLE".equals(mode)) {
            JsonNode answer = actual.path("answer");
            JsonNode app = expected.path("app");
            if (refused
                    && !answer.isTextual()
                    && (app.has("answerContains") || app.has("answerExcludes") || app.has("answerEquals"))) return;
            if (app.has("answerEquals") && !answer.equals(app.get("answerEquals"))) refused = false;
            for (JsonNode term : app.path("answerContains"))
                if (!answer.asText().contains(term.asText())) refused = false;
            for (JsonNode term : app.path("answerExcludes"))
                if (answer.asText().contains(term.asText())) refused = false;
            score.metrics.put("refusalRate", refused ? 1 : 0);
        }
    }

    private static void nodes(CaseScore score, JsonNode app, JsonNode actual) {
        JsonNode keys = actual.path("nodeKeys");
        boolean captured = RetrievalScoring.validIds(keys);
        Set<String> visited = new HashSet<>();
        keys.forEach(node -> visited.add(node.asText()));
        for (JsonNode node : app.path("requiredNodeKeys")) {
            score.check("requiredNodeKeys", node.asText(), captured ? visited.contains(node.asText()) : null, "缺少必经节点");
        }
        for (JsonNode node : app.path("forbiddenNodeKeys")) {
            score.check(
                    "forbiddenNodeKeys",
                    node.asText(),
                    captured || visited.contains(node.asText()) ? !visited.contains(node.asText()) : null,
                    "执行了禁止节点");
        }
        app.path("branchHandles").fields().forEachRemaining(entry -> {
            String id = entry.getKey();
            JsonNode handles = actual.path("branchHandles");
            Boolean matches = null;
            if (actual.path("steps").isArray()) {
                matches = false;
                for (JsonNode step : actual.get("steps")) {
                    if (id.equals(step.path("nodeId").asText())
                            && entry.getValue().equals(step.get("handle"))) {
                        matches = true;
                        break;
                    }
                }
            } else if (handles.isObject()) {
                matches = entry.getValue().equals(handles.get(id));
            }
            score.check("branchHandles", id, matches, "未走预期分支");
        });
    }

    private static void tools(CaseScore score, JsonNode app, JsonNode attempts) {
        boolean complete = attempts.isArray();
        Set<String> names = new HashSet<>();
        for (JsonNode call : attempts) {
            if (EvaluationContract.text(call.path("name")))
                names.add(call.path("name").asText());
            else complete = false;
        }
        for (JsonNode name : app.path("requiredTools")) {
            score.check("requiredTools", name.asText(), complete ? names.contains(name.asText()) : null, "未尝试必需工具");
        }
        for (JsonNode name : app.path("forbiddenTools")) {
            boolean used = names.contains(name.asText());
            score.check("forbiddenTools", name.asText(), complete || used ? !used : null, "尝试调用禁止的工具");
        }
        boolean observed = complete;
        app.path("toolCounts").fields().forEachRemaining(entry -> {
            int count = calls(attempts, entry.getKey()).size();
            score.check(
                    "toolCounts",
                    entry.getKey(),
                    observed ? count == entry.getValue().asInt() : null,
                    "工具尝试次数与预期不一致");
        });
        app.path("toolArguments").fields().forEachRemaining(entry -> {
            String name = entry.getKey();
            List<JsonNode> calls = calls(attempts, name);
            entry.getValue().fields().forEachRemaining(param -> {
                String pointer = param.getKey();
                boolean missing = !observed;
                boolean failed = observed && calls.isEmpty();
                for (JsonNode call : calls) {
                    if (!call.has("arguments")) missing = true;
                    else if (!equal(call.path("arguments").at(pointer), param.getValue())) failed = true;
                }
                Boolean result = missing ? null : Boolean.TRUE;
                if (failed) result = false;
                score.check("toolArguments", name + pointer, result, "工具调用参数与预期不一致");
            });
        });
    }

    private static List<JsonNode> calls(JsonNode attempts, String name) {
        List<JsonNode> result = new ArrayList<>();
        for (JsonNode call : attempts) if (name.equals(call.path("name").asText())) result.add(call);
        return result;
    }

    private static boolean equal(JsonNode actual, JsonNode expected) {
        return actual.equals(
                (left, right) -> {
                    if (left.isNumber() && right.isNumber())
                        return left.decimalValue().compareTo(right.decimalValue());
                    return left.equals(right) ? 0 : 1;
                },
                expected);
    }
}
