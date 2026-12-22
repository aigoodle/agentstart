package io.aigoodle.evaluation.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;

/** Missing evidence must not turn a negative assertion into a pass. A known failure still wins. */
final class CaseScore {
    private final ObjectNode score = JsonUtils.mapper().createObjectNode().put("version", "retrieval.v2/app.v1");
    private final ArrayNode checks = score.putArray("checks");
    final ObjectNode metrics = score.putObject("metrics");
    final ArrayNode missingEvidenceIds = score.putArray("missingEvidenceIds");
    private final boolean criticalCase;
    private boolean failed;
    private boolean incomplete;
    private boolean forbidden;
    private boolean businessAssertion;
    private int turn;

    CaseScore(JsonNode testCase) {
        criticalCase = "critical".equalsIgnoreCase(testCase.path("severity").asText());
    }

    void priorTurn(int number, Runnable evaluate) {
        turn = number;
        try {
            evaluate.run();
        } finally {
            turn = 0;
        }
    }

    boolean inPriorTurn() {
        return turn > 0;
    }

    void check(String rule, String path, Boolean passed, String failure) {
        ObjectNode check =
                checks.addObject().put("rule", rule).put("path", path).put("passed", passed);
        if (inPriorTurn()) check.put("turn", turn);
        if (passed == null) {
            incomplete = true;
            check.put(
                    "message",
                    switch (rule) {
                        case "retrieved", "retrievalNode", "priorTurns" -> failure;
                        default -> "缺少可判定的观测数据";
                    });
        } else if (!passed) {
            failed = true;
            forbidden |= rule.equals("forbiddenTools") || rule.equals("forbiddenNodeKeys");
            check.put("message", failure);
        } else {
            check.put("message", "通过");
        }
        if (!rule.equals("status") && !rule.equals("maxLatencyMs")) businessAssertion = true;
    }

    void latency(JsonNode rules, JsonNode observation) {
        JsonNode actual = observation.path("latencyMs");
        long bound = rules.path("maxLatencyMs").asLong();
        check(
                "maxLatencyMs",
                "latencyMs",
                actual.isNumber() && actual.asDouble() >= 0 ? actual.asDouble() <= bound : null,
                "耗时超过 " + bound + " ms");
    }

    ObjectNode result() {
        boolean unjudged = incomplete || !businessAssertion;
        score.put("verdict", failed ? "FAIL" : unjudged ? "UNJUDGED" : "PASS");
        if (!failed && unjudged) score.putNull("passed");
        else score.put("passed", !failed);
        score.put("critical", forbidden || (failed && criticalCase));
        if (!businessAssertion) score.put("note", "未配置可判定的业务断言，仅记录执行状态");
        return score;
    }
}
