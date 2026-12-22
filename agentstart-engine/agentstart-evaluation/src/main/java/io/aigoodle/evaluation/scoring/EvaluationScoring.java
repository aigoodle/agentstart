package io.aigoodle.evaluation.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/** Deterministic, side-effect-free scoring of a frozen observation. Never executes the target. */
public final class EvaluationScoring {

    public void validate(JsonNode testCase) {
        EvaluationContract.validate(testCase);
    }

    public void validateRules(JsonNode rules) {
        EvaluationContract.validateRules(rules);
    }

    public ObjectNode score(JsonNode testCase, JsonNode observation, JsonNode plan) {
        JsonNode expected = testCase.path("expected");
        JsonNode rules = plan.path("rules");
        CaseScore score = new CaseScore(testCase);
        boolean ragOnly = ragOnly(testCase, plan);
        ApplicationScoring.priorTurns(score, testCase.at("/input/turns").size(), expected.path("app"), observation);
        RetrievalScoring.evaluate(score, expected.path("retrieval"), observation, plan, ragOnly);
        if (!ragOnly) {
            ApplicationScoring.evaluate(score, expected.path("app"), observation);
            ApplicationScoring.refusal(score, expected, observation);
        }
        if (rules.has("maxLatencyMs")
                && (ragOnly || !rules.path("maxLatencyMs").equals(expected.at("/app/maxLatencyMs")))) {
            score.latency(rules, observation);
        }
        if (plan.hasNonNull("judge")) {
            JsonNode judge = observation.path("judge");
            JsonNode value = judge.path("score");
            boolean valid = value.isNumber()
                    && value.asDouble() >= 0
                    && value.asDouble() <= 1
                    && judge.path("passed").isBoolean();
            if (valid) score.metrics.put("judgeScore", value.asDouble());
            score.check("judge", "judge", valid ? judge.path("passed").asBoolean() : null, "语义评分未通过");
        }
        return score.result();
    }

    public ObjectNode summarize(List<JsonNode> items, JsonNode plan) {
        return EvaluationReport.summarize(items, plan);
    }

    public ObjectNode compare(List<JsonNode> baselineItems, List<JsonNode> candidateItems, JsonNode plan) {
        return EvaluationComparison.compare(baselineItems, candidateItems, plan);
    }

    static boolean ragOnly(JsonNode testCase, JsonNode plan) {
        return switch (plan.path("targetType").asText()) {
            case "RAG" -> true;
            case "OFFLINE", "" -> !testCase.path("expected").hasNonNull("app");
            default -> false;
        };
    }
}
