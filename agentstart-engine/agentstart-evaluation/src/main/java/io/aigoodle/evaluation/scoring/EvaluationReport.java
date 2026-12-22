package io.aigoodle.evaluation.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class EvaluationReport {
    private static final class Metric {
        int applicable;
        int measured;
        double sum;

        void record(boolean applies, JsonNode value) {
            if (applies || value.isNumber()) applicable++;
            if (value.isNumber()) {
                measured++;
                sum += value.asDouble();
            }
        }
    }

    private static final class Calibration {
        int reviewed;
        int machineCount;
        int machineAgreed;
        int judgeCount;
        int judgeAgreed;

        void record(JsonNode item) {
            // Reviews arrive in ascending revision order. Each execution contributes at most one vote.
            JsonNode reviews = item.path("reviews");
            if (!reviews.isArray()) return;
            for (int i = reviews.size() - 1; i >= 0; i--) {
                Boolean human = decision(reviews.get(i).path("decision"));
                if (human == null) continue;
                reviewed++;
                // The effective score already reflects the review and cannot stand in for the original verdict.
                Boolean machine = decision(item.at("/machineScore/verdict"));
                if (machine != null) {
                    machineCount++;
                    if (human.equals(machine)) machineAgreed++;
                }
                JsonNode judge = item.at("/observation/judge/passed");
                if (judge.isBoolean()) {
                    judgeCount++;
                    if (human == judge.booleanValue()) judgeAgreed++;
                }
                return;
            }
        }

        void writeTo(ObjectNode report) {
            report.putObject("calibration")
                    .put("reviewed", reviewed)
                    .put("machineCount", machineCount)
                    .put("machineAgreed", machineAgreed)
                    .put("judgeCount", judgeCount)
                    .put("judgeAgreed", judgeAgreed);
        }
    }

    static final class Gate {
        private boolean blocked;
        private final List<String> reasons = new ArrayList<>();

        void requireReview(String reason) {
            reasons.add(reason);
        }

        void block(String reason) {
            blocked = true;
            reasons.add(reason);
        }

        void finish(ObjectNode report) {
            report.put("recommendation", blocked ? "BLOCK" : reasons.isEmpty() ? "PASS" : "REVIEW");
            report.set("reasons", JsonUtils.mapper().valueToTree(reasons));
        }
    }

    private EvaluationReport() {}

    static ObjectNode summarize(List<JsonNode> items, JsonNode plan) {
        ObjectNode result = JsonUtils.mapper().createObjectNode();
        Calibration calibration = new Calibration();
        Map<String, Metric> metrics = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(RetrievalScoring.RANKING);
        keys.addAll(RetrievalScoring.NEGATIVE);
        keys.addAll(List.of(
                "refusalRate",
                "falseRefusalRate",
                "citationCoverage",
                "citationAccuracy",
                "judgeScore",
                "nodeCoverage"));
        keys.forEach(key -> metrics.put(key, new Metric()));
        List<Double> elapsed = new ArrayList<>();
        BigDecimal cost = BigDecimal.ZERO;
        long tokens = 0, judgeTokens = 0;
        int costCount = 0,
                tokenCount = 0,
                judgeTokenCount = 0,
                success = 0,
                passed = 0,
                failed = 0,
                critical = 0,
                errors = 0,
                cancelled = 0;
        Map<String, List<Boolean>> samples = new HashMap<>();
        for (JsonNode item : items) {
            JsonNode testCase = item.path("testCase");
            String caseKey = item.path("caseKey").asText();
            JsonNode actual = item.path("observation");
            JsonNode score = item.path("score");
            String status = item.path("status").asText();
            boolean completed = "COMPLETED".equals(status);
            if (completed) calibration.record(item);
            if (completed && ApplicationScoring.successful(actual.path("status"))) success++;
            if ("ERROR".equals(status)) errors++;
            if ("CANCELLED".equals(status)) cancelled++;
            Boolean pass = verdict(item);
            List<Boolean> repeats = samples.computeIfAbsent(caseKey, key -> new ArrayList<>());
            if (pass != null) {
                if (pass) passed++;
                else failed++;
                repeats.add(pass);
            }
            if (score.path("critical").asBoolean(false)) critical++;
            recordMetrics(metrics, testCase, plan, completed ? score.path("metrics") : null, actual);
            JsonNode duration = actual.path("latencyMs");
            if (duration.isNumber() && duration.asDouble() >= 0) elapsed.add(duration.asDouble());
            JsonNode usage = actual.has("tokens") ? actual.path("tokens") : actual.path("tokenCount");
            if (usage.isIntegralNumber() && usage.canConvertToInt() && usage.asInt() >= 0) {
                tokens += usage.asInt();
                tokenCount++;
            }
            JsonNode judgeUsage = actual.at("/judge/tokens");
            if (judgeUsage.isIntegralNumber() && judgeUsage.canConvertToInt() && judgeUsage.asInt() >= 0) {
                judgeTokens += judgeUsage.asInt();
                judgeTokenCount++;
            }
            if (actual.path("cost").isNumber() && actual.path("cost").asDouble() >= 0) {
                cost = cost.add(actual.path("cost").decimalValue());
                costCount++;
            }
        }
        int judged = passed + failed;
        int total = items.size();
        result.put("total", total)
                .put("succeeded", success)
                .put("judged", judged)
                .put("passed", passed)
                .put("failed", failed)
                .put("unjudged", total - judged)
                .put("criticalFailures", critical)
                .put("errors", errors)
                .put("cancelled", cancelled);
        result.put("passRate", ratio(passed, total));
        result.put("successRate", ratio(success, total));
        result.put("judgedRate", ratio(judged, total));
        result.put("judgedPassRate", ratio(passed, judged));
        calibration.writeTo(result);
        ObjectNode values = result.putObject("metrics");
        ObjectNode coverage = result.putObject("coverage");
        metrics.forEach((key, v) -> {
            values.put(key, ratio(v.sum, v.measured));
            coverage.putObject(key).put("applicable", v.applicable).put("measured", v.measured);
        });
        int planned = plan.path("repeats").asInt(1);
        int fullyJudged = 0, allPassed = 0, unstable = 0;
        for (List<Boolean> repeats : samples.values()) {
            if (repeats.size() != planned) continue;
            fullyJudged++;
            if (!repeats.contains(false)) allPassed++;
            else if (repeats.contains(true)) unstable++;
        }
        result.put("caseCount", samples.size()).put("fullyJudgedCases", fullyJudged);
        result.put("allPassRate", ratio(allPassed, samples.size()));
        result.put("flipRate", planned > 1 ? ratio(unstable, fullyJudged) : null);
        elapsed.sort(Double::compare);
        result.put("p50Ms", percentile(elapsed, 0.5));
        result.put("p95Ms", percentile(elapsed, 0.95));
        result.put("timedItems", elapsed.size()).put("tokenItems", tokenCount).put("costItems", costCount);
        result.put("judgeTokenItems", judgeTokenCount);
        if (judgeTokenCount > 0) result.put("judgeTokens", judgeTokens);
        else result.putNull("judgeTokens");
        if (tokenCount > 0) result.put("tokens", tokens);
        else result.putNull("tokens");
        if (costCount > 0) result.put("cost", cost);
        else result.putNull("cost");
        recommend(result, plan);
        return result;
    }

    private static void recordMetrics(
            Map<String, Metric> counters, JsonNode testCase, JsonNode plan, JsonNode measured, JsonNode actual) {
        JsonNode expected = testCase.path("expected");
        String mode = expected.path("retrieval").path("mode").asText();
        boolean positive = "ANSWERABLE".equals(mode);
        boolean negative = "UNANSWERABLE".equals(mode);
        boolean app = !EvaluationScoring.ragOnly(testCase, plan);
        counters.forEach((key, counter) -> {
            boolean applies =
                    switch (key) {
                        case "judgeScore" -> plan.hasNonNull("judge");
                        case "citationCoverage" -> app
                                && expected.path("app").path("requireCitation").asBoolean();
                        case "citationAccuracy" -> app
                                && positive
                                && actual.path("citedSegmentIds").size() > 0;
                        case "refusalRate" -> app && negative;
                        case "falseRefusalRate" -> app && positive;
                        case "nodeCoverage" -> app
                                && (positive || negative)
                                && (actual.has("retrievals")
                                        || expected.path("retrieval").hasNonNull("nodeKey")
                                        || plan.hasNonNull("retrievalNodeId"));
                        default -> RetrievalScoring.RANKING.contains(key) ? positive : negative;
                    };
            counter.record(
                    applies,
                    measured == null
                            ? com.fasterxml.jackson.databind.node.MissingNode.getInstance()
                            : measured.path(key));
        });
    }

    private static void recommend(ObjectNode result, JsonNode plan) {
        JsonNode rules = plan.path("rules");
        Gate gate = new Gate();
        if (result.path("criticalFailures").asInt() > 0) gate.block("存在关键失败或禁止动作");
        int cases = result.path("caseCount").asInt();
        if (cases < rules.path("minCases").asInt(1)) gate.requireReview("有效样本量不足");
        if (result.path("unjudged").asInt() > 0
                || result.path("fullyJudgedCases").asInt() != cases) gate.requireReview("存在未完成或未判定的用例");
        if (result.path("succeeded").asInt() != result.path("total").asInt()) gate.requireReview("部分用例未成功执行");
        boolean retrievalGate = "RAG".equals(plan.path("targetType").asText()) && rules.has("minRecallAtK");
        if (result.path("failed").asInt() > 0 && !rules.has("minPassRate") && !retrievalGate)
            gate.requireReview("存在未通过用例，请复核或设置绝对下限");
        for (String name : List.of("passRate", "recallAtK")) {
            boolean passRate = "passRate".equals(name);
            JsonNode min = rules.path(passRate ? "minPassRate" : "minRecallAtK");
            if (!min.isNumber()) continue;
            JsonNode value =
                    passRate ? result.path("passRate") : result.path("metrics").path(name);
            JsonNode coverage = result.path("coverage").path(name);
            if (!value.isNumber()
                    || coverage.path("measured").asInt()
                            != coverage.path("applicable").asInt()
                    || passRate && result.path("unjudged").asInt() > 0) gate.requireReview(name + " 缺少可用观测");
            else if (value.asDouble() < min.asDouble()) gate.block(name + " 低于下限 " + min.asDouble());
        }
        gate.finish(result);
    }

    static Boolean verdict(JsonNode item) {
        if (!item.path("status").asText().equals("COMPLETED")) return null;
        return decision(item.path("score").path("verdict"));
    }

    private static Boolean decision(JsonNode value) {
        return switch (value.asText()) {
            case "PASS" -> Boolean.TRUE;
            case "FAIL" -> Boolean.FALSE;
            default -> null;
        };
    }

    private static Double ratio(double numerator, int denominator) {
        return denominator == 0 ? null : numerator / denominator;
    }

    private static Double percentile(List<Double> sorted, double p) {
        return sorted.isEmpty() ? null : sorted.get((int) Math.ceil(sorted.size() * p) - 1);
    }
}
