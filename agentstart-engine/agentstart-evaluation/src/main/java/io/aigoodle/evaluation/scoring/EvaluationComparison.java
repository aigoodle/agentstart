package io.aigoodle.evaluation.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;

final class EvaluationComparison {
    private record PairKey(String caseKey, int repeatNo) {}

    private EvaluationComparison() {}

    static ObjectNode compare(List<JsonNode> baselineItems, List<JsonNode> candidateItems, JsonNode plan) {
        ObjectNode baseline = EvaluationReport.summarize(baselineItems, plan);
        ObjectNode candidate = EvaluationReport.summarize(candidateItems, plan);
        ObjectNode result = JsonUtils.mapper().createObjectNode();
        result.set("baseline", baseline);
        result.set("candidate", candidate);
        ObjectNode deltas = result.putObject("deltas");
        delta(deltas, "passRate", baseline, candidate);
        baseline.path("metrics")
                .fieldNames()
                .forEachRemaining(key -> delta(deltas, key, baseline.path("metrics"), candidate.path("metrics")));
        Map<PairKey, JsonNode> left = index(baselineItems), right = index(candidateItems);
        var keys = new LinkedHashSet<>(left.keySet());
        keys.addAll(right.keySet());
        var pairs = result.putArray("pairs");
        int regressed = 0, fixed = 0, stillPassed = 0, stillFailed = 0, unjudged = 0;
        Map<String, List<Integer>> caseDeltas = new LinkedHashMap<>();
        for (PairKey key : keys) {
            JsonNode a = left.get(key), b = right.get(key);
            Boolean before = a == null ? null : EvaluationReport.verdict(a);
            Boolean after = b == null ? null : EvaluationReport.verdict(b);
            String change;
            // The service verifies the frozen version/hash. Resolved node IDs can differ across snapshots.
            if (before == null || after == null) {
                change = "UNJUDGED";
                unjudged++;
            } else {
                if (before && !after) {
                    change = "REGRESSED";
                    regressed++;
                } else if (!before && after) {
                    change = "FIXED";
                    fixed++;
                } else if (before) {
                    change = "STILL_PASSED";
                    stillPassed++;
                } else {
                    change = "STILL_FAILED";
                    stillFailed++;
                }
                caseDeltas
                        .computeIfAbsent(key.caseKey(), unused -> new ArrayList<>())
                        .add(Boolean.compare(after, before));
            }
            pairs.addObject()
                    .put("caseKey", key.caseKey())
                    .put("repeatNo", key.repeatNo())
                    .put("change", change);
        }
        result.put("regressed", regressed)
                .put("fixed", fixed)
                .put("stillPassed", stillPassed)
                .put("stillFailed", stillFailed)
                .put("unjudged", unjudged);
        EvaluationReport.Gate gate = new EvaluationReport.Gate();
        for (JsonNode reason : candidate.path("reasons")) {
            if ("BLOCK".equals(candidate.path("recommendation").asText())) gate.block(reason.asText());
            else gate.requireReview(reason.asText());
        }
        if (unjudged > 0 || keys.isEmpty()) {
            gate.requireReview("基线或候选存在缺失或未判定的用例");
        } else {
            if (caseDeltas.size() >= 2) bootstrap(result, caseDeltas);
            JsonNode rules = plan.path("rules");
            checkDrop(gate, rules.path("maxPassRateDrop"), deltas.get("passRate"), "业务通过率");
            if (rules.has("maxPassRateDrop") && result.has("passRateDelta95")) {
                JsonNode range = result.get("passRateDelta95");
                double limit = -rules.get("maxPassRateDrop").asDouble();
                if (range.get("low").asDouble() < limit && range.get("high").asDouble() >= limit) {
                    gate.requireReview("通过率差值的 95% 区间跨越容忍边界");
                }
            }
            JsonNode maxRecallDrop = rules.path("maxRecallDrop");
            if (maxRecallDrop.isNumber()) {
                JsonNode a = baseline.path("coverage").path("recallAtK");
                JsonNode b = candidate.path("coverage").path("recallAtK");
                if (!a.equals(b)
                        || a.path("measured").asInt() != a.path("applicable").asInt())
                    gate.requireReview("召回率的实测样本不完整");
                else checkDrop(gate, maxRecallDrop, deltas.get("recallAtK"), "召回率");
            }
        }
        gate.finish(result);
        return result;
    }

    private static void delta(ObjectNode result, String key, JsonNode a, JsonNode b) {
        if (a.path(key).isNumber() && b.path(key).isNumber())
            result.put(key, b.get(key).asDouble() - a.get(key).asDouble());
        else result.putNull(key);
    }

    private static void checkDrop(EvaluationReport.Gate gate, JsonNode allowed, JsonNode change, String label) {
        if (!allowed.isNumber()) return;
        if (change == null || !change.isNumber()) gate.requireReview(label + " 无法比较");
        else if (-change.asDouble() > allowed.asDouble() + 1e-12) gate.block(label + " 降幅超过 " + allowed.asDouble());
    }

    private static Map<PairKey, JsonNode> index(List<JsonNode> items) {
        Map<PairKey, JsonNode> index = new LinkedHashMap<>();
        for (JsonNode item : items) {
            PairKey key = new PairKey(
                    item.path("caseKey").asText(), item.path("repeatNo").asInt());
            if (index.put(key, item) != null) throw new IllegalArgumentException("同一用例和重复序号只能包含一个有效结果");
        }
        return index;
    }

    /** Resample whole cases so multiple trials of one prompt are not treated as independent questions. */
    private static void bootstrap(ObjectNode report, Map<String, List<Integer>> caseDeltas) {
        double[] observed = caseDeltas.values().stream()
                .mapToDouble(repeats ->
                        repeats.stream().mapToInt(Integer::intValue).average().orElseThrow())
                .sorted()
                .toArray();
        double[] distribution = new double[1000];
        Random random = new Random(317);
        for (int i = 0; i < distribution.length; i++) {
            double sum = 0;
            for (int j = 0; j < observed.length; j++) sum += observed[random.nextInt(observed.length)];
            distribution[i] = sum / observed.length;
        }
        Arrays.sort(distribution);
        report.putObject("passRateDelta95")
                .put("low", distribution[24])
                .put("high", distribution[974])
                .put("cases", observed.length);
    }
}
