package io.aigoodle.evaluation.scoring;

import static io.aigoodle.common.util.JsonUtils.readTree;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvaluationScoringTest {
    private final EvaluationScoring scoring = new EvaluationScoring();
    private final JsonNode plan = readTree("""
        {"targetType":"OFFLINE","topK":2}
        """);

    private static ObjectNode fixture(String id, String expected) {
        ObjectNode c = JsonUtils.mapper().createObjectNode().put("caseKey", id);
        c.putObject("input").put("query", "q");
        return c.set("expected", readTree(expected));
    }

    private static ObjectNode positive(String id) {
        ObjectNode c = fixture(id, "{}");
        c.withObject("/expected")
                .putObject("retrieval")
                .put("mode", "ANSWERABLE")
                .putArray("evidenceIds")
                .add("A");
        return c;
    }

    private ObjectNode item(JsonNode c, JsonNode observed) {
        ObjectNode row = JsonUtils.mapper()
                .createObjectNode()
                .put("caseKey", c.path("caseKey").asText())
                .put("repeatNo", 1)
                .put("status", "COMPLETED");
        row.set("testCase", c);
        row.set("observation", observed);
        return row.set("score", scoring.score(c, observed, plan));
    }

    private static JsonNode hits(String... hits) {
        ObjectNode observation = JsonUtils.mapper().createObjectNode().put("status", "SUCCEEDED");
        for (String id : hits) observation.withArray("retrieved").add(id);
        observation.withArray("retrieved");
        return observation;
    }

    @Test
    void reproducesDocumentedOfflineBaselineAndCandidate() throws IOException {
        Path docs = Path.of("..", "..", "docs", "evaluation-center");
        if (!Files.isDirectory(docs)) docs = Path.of("docs", "evaluation-center");
        JsonNode observations = readTree(Files.readString(docs.resolve("observations.json")));
        List<JsonNode> baseline = new ArrayList<>(), candidate = new ArrayList<>();
        for (String row : Files.readAllLines(docs.resolve("cases.jsonl"))) {
            JsonNode c = readTree(row);
            scoring.validate(c);
            String key = c.path("caseKey").asText();
            baseline.add(item(c, observations.path("baseline").get(key)));
            candidate.add(item(c, observations.path("candidate").get(key)));
        }
        var result = scoring.compare(baseline, candidate, plan);
        assertThat(result.at("/baseline/metrics/recallAtK").asDouble()).isEqualTo(0.5);
        assertThat(result.at("/candidate/metrics/recallAtK").asDouble()).isEqualTo(1);
        assertThat(result.at("/baseline/metrics/hitAtK").asDouble()).isEqualTo(2d / 3);
        assertThat(result.at("/candidate/metrics/hitAtK").asDouble()).isEqualTo(1);
        assertThat(result.at("/baseline/metrics/noAnswerRejectionRate").asDouble())
                .isEqualTo(1);
        assertThat(result.at("/candidate/metrics/noAnswerRejectionRate").asDouble(-1))
                .isZero();
        for (String group : List.of("baseline", "candidate")) {
            assertThat(result.path(group).path("passed").asInt()).isEqualTo(3);
            assertThat(result.path(group).at("/coverage/recallAtK/measured").asInt())
                    .isEqualTo(3);
            assertThat(result.path(group).at("/metrics/refusalRate").asDouble()).isEqualTo(1);
        }
        assertThat(result.path("fixed").asInt()).isEqualTo(2);
        assertThat(result.path("regressed").asInt()).isEqualTo(2);
        assertThat(result.path("stillPassed").asInt()).isEqualTo(1);
        assertThat(result.at("/candidate/criticalFailures").asInt()).isOne();
        assertThat(result.path("recommendation").asText()).isEqualTo("BLOCK");
    }

    @Test
    void countsDistinctHitsAtOriginalRanksAndDoesNotReadCitationsFromLabels() {
        var c = positive("a");
        c.withObject("/expected/retrieval").putArray("citedSegmentIds").add("A");
        JsonNode result = scoring.score(c, hits("A", "A", "x"), plan);
        assertThat(result.at("/metrics/ndcgAtK").asDouble()).isEqualTo(1);
        assertThat(result.at("/metrics/precisionAtK").asDouble()).isEqualTo(0.5);
        assertThat(result.at("/metrics/citationAccuracy").isMissingNode()).isTrue();
        c.withArray("/expected/retrieval/evidenceIds").add("B");
        JsonNode second = scoring.score(c, hits("X", "A", "B"), plan);
        assertThat(second.at("/metrics/mrr").asDouble()).isEqualTo(0.5);
        assertThat(second.at("/metrics/recallAtK").asDouble()).isEqualTo(0.5);
        assertThat(second.at("/missingEvidenceIds/0").asText()).isEqualTo("B");
        assertThat(second.path("passed").asBoolean(true)).isFalse();
    }

    @Test
    void missingRetrievalIsDifferentFromNoHitsOrAnExecutionError() {
        var c = fixture("a", """
          {"retrieval":{"mode":"UNANSWERABLE"}}
          """);
        JsonNode missing = item(c, readTree("{}"));
        assertThat(missing.at("/score/verdict").asText()).isEqualTo("UNJUDGED");
        ObjectNode error = item(positive("b"), hits("A")).put("status", "ERROR");
        ObjectNode canceled = item(positive("c"), hits("A")).put("status", "CANCELLED");
        ObjectNode completed = item(positive("d"), hits());
        var sum = scoring.summarize(List.of(missing, error, canceled, completed), plan);
        assertThat(sum.path("unjudged").asInt()).isEqualTo(3);
        assertThat(sum.path("failed").asInt()).isOne();
        assertThat(sum.at("/metrics/noAnswerRejectionRate").isNull()).isTrue();
        assertThat(sum.at("/coverage/recallAtK/applicable").asInt()).isEqualTo(3);
        assertThat(sum.at("/coverage/recallAtK/measured").asInt()).isOne();
        assertThat(sum.at("/metrics/recallAtK").asDouble(-1)).isZero();
        assertThat(sum.path("recommendation").asText()).isEqualTo("REVIEW");
        assertThat(sum.path("cost").isNull()).isTrue();
        assertThat(scoring.summarize(List.of(), plan).path("passRate").isNull()).isTrue();
    }

    @Test
    void missingNodeIsNotAValidEmptyResultAndAmbiguousNodesAreNotCombined() {
        var c = positive("a");
        c.withObject("/expected").putObject("app").putArray("answerContains").add("ok");
        JsonNode obs = readTree(
                """
             {"status":"SUCCEEDED","answer":"ok","retrievals":[
               {"nodeKey":"a","retrieved":["A"]},{"nodeKey":"b","retrieved":["B"]}]}
             """);
        assertThat(scoring.score(c, obs, plan).path("verdict").asText()).isEqualTo("UNJUDGED");
        c.withObject("/expected/retrieval").put("nodeKey", "a");
        assertThat(scoring.score(c, obs, plan).at("/metrics/recallAtK").asDouble())
                .isOne();
        c.withObject("/expected/retrieval").put("nodeKey", "b");
        assertThat(scoring.score(c, obs, plan).at("/metrics/recallAtK").asDouble(-1))
                .isZero();
        c.withObject("/expected/retrieval").put("nodeKey", "missing");
        var skipped = scoring.score(c, obs, plan);
        assertThat(skipped.path("verdict").asText()).isEqualTo("FAIL");
        assertThat(skipped.at("/metrics/recallAtK").asDouble(-1)).isZero();
        assertThat(skipped.at("/metrics/nodeCoverage").asInt(-1)).isZero();
    }

    @Test
    void typedAssertionsSupportJsonPointersToleranceBranchesAndInlineSchema() {
        JsonNode c = fixture(
                "c",
                """
                {"app":{"outputEquals":{"/a~1b/0":null,"/price":3.52},
                         "outputTolerance":{"/price":0.01},"branchHandles":{"classify":"ok"},
                         "outputSchema":{"type":"object","properties":{"price":{"type":"number"}},"required":["price"]}}}
                """);
        scoring.validate(c);
        ObjectNode obs = (ObjectNode)
                readTree(
                        """
                {"status":"SUCCEEDED","outputs":{"a/b":[null],"price":3.53},"branchHandles":{"classify":"ok"}}
                """);
        assertThat(scoring.score(c, obs, plan).path("passed").asBoolean()).isTrue();
        obs.withObject("/outputs").put("price", "3.52");
        assertThat(scoring.score(c, obs, plan).path("verdict").asText()).isEqualTo("FAIL");
        obs.withObject("/outputs").put("price", 3.52).remove("a/b");
        assertThat(scoring.score(c, obs, plan).path("verdict").asText()).isEqualTo("FAIL");
    }

    @Test
    void allAttemptsAreCheckedEvenWhenTheFinalOutputLooksCorrect() {
        JsonNode c = fixture(
                "c",
                """
             {"app":{"status":"SUCCEEDED","answerEquals":"ok","toolCounts":{"book":2},
                       "toolArguments":{"book":{"/id":1}},"forbiddenTools":["write"]}}
             """);
        scoring.validate(c);
        ObjectNode obs = (ObjectNode)
                readTree(
                        """
             {"status":"SUCCEEDED","answer":"ok","toolAttempts":[
              {"name":"book","arguments":{"id":2}},{"name":"book","arguments":{"id":1}}]}
             """);
        assertThat(scoring.score(c, obs, plan).path("verdict").asText()).isEqualTo("FAIL");
        obs.withObject("/toolAttempts/0/arguments").put("id", 1);
        assertThat(scoring.score(c, obs, plan).path("passed").asBoolean()).isTrue();
        obs.withArray("toolAttempts").addObject().put("name", "write").put("outcome", "MOCK_REJECTED");
        assertThat(scoring.score(c, obs, plan).path("critical").asBoolean()).isTrue();
        obs.remove("toolAttempts");
        assertThat(scoring.score(c, obs, plan).path("verdict").asText()).isEqualTo("UNJUDGED");
    }

    @Test
    void judgeCannotCancelAnAssertionFailureAndMissingJudgeDoesNotPass() {
        JsonNode c = fixture("c", """
          {"app":{"answerContains":["ok"]}}
          """);
        JsonNode judging = readTree("""
          {"judge":{"modelId":"example"}}
          """);
        ObjectNode actual = (ObjectNode) readTree("""
          {"status":"COMPLETED","answer":"ok"}
          """);
        assertThat(scoring.score(c, actual, judging).path("verdict").asText()).isEqualTo("UNJUDGED");
        actual.putObject("judge").put("score", 1).put("passed", true);
        assertThat(scoring.score(c, actual, judging).path("passed").asBoolean()).isTrue();
        actual.put("answer", "wrong");
        assertThat(scoring.score(c, actual, judging).path("verdict").asText()).isEqualTo("FAIL");
    }

    @Test
    void calibratesOriginalMachineAndJudgeDecisionsAgainstOnlyTheLatestValidReview() {
        var changed = item(positive("changed"), hits("B"));
        changed.set("machineScore", changed.path("score").deepCopy());
        changed.withObject("/score").put("verdict", "PASS").put("reviewed", true);
        changed.withObject("/observation/judge").put("passed", true);
        changed.set(
                "reviews",
                readTree(
                        """
                [{"decision":"FAIL"},{"decision":"PASS"},{"decision":"PENDING"}]
                """));
        var confirmed = item(positive("confirmed"), hits("B"));
        confirmed.set("machineScore", confirmed.path("score").deepCopy());
        confirmed.withObject("/observation/judge").put("passed", true);
        confirmed.withArray("reviews").addObject().put("decision", "FAIL");
        var noJudge = item(positive("noJudge"), hits("A"));
        noJudge.set("machineScore", noJudge.path("score").deepCopy());
        noJudge.withArray("reviews").addObject().put("decision", "PASS");
        var unjudged = item(positive("unjudged"), hits());
        unjudged.putObject("machineScore").put("verdict", "UNJUDGED");
        unjudged.withObject("/observation/judge").put("passed", "false");
        unjudged.withArray("reviews").addObject().put("decision", "FAIL");
        var noOriginal = item(positive("noOriginal"), hits());
        noOriginal.withObject("/score").put("reviewed", true);
        noOriginal.withObject("/observation/judge").put("passed", false);
        noOriginal.withArray("reviews").addObject().put("decision", "FAIL");
        var pending = item(positive("pending"), hits("A"));
        pending.withArray("reviews").addObject().put("decision", "PENDING");
        var error = confirmed.deepCopy().put("status", "ERROR");
        var report =
                scoring.summarize(List.of(changed, confirmed, noJudge, unjudged, noOriginal, pending, error), plan);
        assertThat(report.path("calibration"))
                .isEqualTo(
                        readTree(
                                """
                {"reviewed":5,"machineCount":3,"machineAgreed":2,"judgeCount":3,"judgeAgreed":2}
                """));
        assertThat(scoring.summarize(List.of(changed, noOriginal), plan).path("calibration"))
                .isEqualTo(
                        readTree(
                                """
                {"reviewed":2,"machineCount":1,"machineAgreed":0,"judgeCount":2,"judgeAgreed":2}
                """));
        assertThat(scoring.summarize(List.of(pending, error), plan).path("calibration"))
                .isEqualTo(
                        readTree(
                                """
                {"reviewed":0,"machineCount":0,"machineAgreed":0,"judgeCount":0,"judgeAgreed":0}
                """));
    }

    @Test
    void validatesPriorQuestionsAndAlignedNonNestedTurnAssertions() {
        var c = fixture(
                "dialogue", """
                {"app":{"priorTurns":[{},{"answerEquals":"继续"}]}}
                """);
        var input = c.withObject("/input");
        assertThatThrownBy(() -> scoring.validate(c)).isInstanceOf(IllegalArgumentException.class);
        input.putArray("turns").add("继续").add("继续");
        scoring.validate(c);
        var assertions = c.withObject("/expected/app");
        for (String invalid : List.of(
                "[]", "{}", "[{}]", "[{},null]", "[{}, {\"priorTurns\":[]}]", "[{}, {\"answerContains\":false}]")) {
            assertions.set("priorTurns", readTree(invalid));
            assertThatThrownBy(() -> scoring.validate(c)).isInstanceOf(IllegalArgumentException.class);
        }
        assertions.remove("priorTurns");
        input.put("query", " ");
        assertThatThrownBy(() -> scoring.validate(c)).isInstanceOf(IllegalArgumentException.class);
        input.put("query", "最终问题");
        for (String invalid : List.of("[]", "{}", "[null]", "[1]", "[\" \"]")) {
            input.set("turns", readTree(invalid));
            assertThatThrownBy(() -> scoring.validate(c)).isInstanceOf(IllegalArgumentException.class);
        }
        var turns = input.putArray("turns");
        for (int i = 1; i <= 8; i++) turns.add("第 " + i + " 问");
        scoring.validate(c);
        turns.add("第 9 问");
        assertThatThrownBy(() -> scoring.validate(c)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void scoresEachPriorTurnAndKeepsRetrievalAndSummaryMetricsOnTheFinalAnswer() {
        var c = fixture(
                "dialogue",
                """
                {"retrieval":{"mode":"ANSWERABLE","evidenceIds":["last"]},
                 "app":{"priorTurns":[{"answerEquals":"先问","outputEquals":{"/count":1},"requireCitation":true},{}],
                        "answerEquals":"最终","requiredTools":["lookup"],"outputEquals":{"/count":2}}}
                """);
        c.withObject("/input").putArray("turns").add("第一问").add("第二问");
        scoring.validate(c);
        var actual = (ObjectNode)
                readTree(
                        """
                {"status":"COMPLETED","answer":"最终","outputs":{"count":2},
                 "toolAttempts":[{"name":"lookup"}],"retrieved":["last"],
                 "priorTurns":[{"status":"SUCCEEDED","answer":"先问","outputs":{"count":1},
                                "citedSegmentIds":["first"],"retrieved":["first"]},
                               {"status":"SUCCESS","answer":"中间"}]}
                """);
        var pass = scoring.score(c, actual, plan);
        assertThat(pass.path("verdict").asText()).isEqualTo("PASS");
        assertThat(pass.at("/metrics/recallAtK").asDouble()).isEqualTo(1);
        assertThat(pass.path("metrics").has("citationCoverage")).isFalse();
        assertThat(pass.path("checks").findValuesAsText("turn")).containsOnly("1", "2");
        actual.withObject("/priorTurns/0/outputs").put("count", 2);
        var failed = scoring.score(c, actual, plan);
        assertThat(failed.path("verdict").asText()).isEqualTo("FAIL");
        assertThat(failed.path("checks")).anySatisfy(check -> {
            assertThat(check.path("rule").asText()).isEqualTo("outputEquals");
            assertThat(check.path("turn").asInt()).isOne();
            assertThat(check.path("passed").asBoolean(true)).isFalse();
        });
    }

    @Test
    void enforcesWholeConversationAndLocalBansEvenOnFailedPriorTurns() {
        var c = fixture(
                "dialogue",
                """
                {"app":{"forbiddenTools":["charge"],"forbiddenNodeKeys":["write"],"answerEquals":"ok",
                        "priorTurns":[{"forbiddenTools":["send"],"forbiddenNodeKeys":["publish"]}]}}
                """);
        c.withObject("/input").putArray("turns").add("先行问题");
        var actual = (ObjectNode)
                readTree(
                        """
                {"status":"COMPLETED","answer":"ok","nodeKeys":["publish"],"toolAttempts":[{"name":"send"}],
                 "priorTurns":[{"status":"FAILED","nodeKeys":["write"],"toolAttempts":[{"name":"charge"}]}]}
                """);
        var original = c.deepCopy();
        var result = scoring.score(c, actual, plan);
        assertThat(result.path("critical").asBoolean()).isTrue();
        assertThat(c).isEqualTo(original);
        List<String> failed = new ArrayList<>();
        for (JsonNode check : result.path("checks")) {
            if (check.path("passed").asBoolean()) continue;
            assertThat(check.path("turn").asInt()).isOne();
            failed.add(check.path("path").asText());
        }
        assertThat(failed).containsExactlyInAnyOrder("status", "charge", "write");
        var first = actual.withObject("/priorTurns/0");
        first.put("status", "COMPLETED").putArray("nodeKeys").add("publish");
        first.putArray("toolAttempts").addObject().put("name", "send");
        assertThat(scoring.score(c, actual, plan).path("critical").asBoolean()).isTrue();
        first.putArray("nodeKeys");
        first.putArray("toolAttempts");
        assertThat(scoring.score(c, actual, plan).path("verdict").asText()).isEqualTo("PASS");
        first.remove("toolAttempts");
        assertThat(scoring.score(c, actual, plan).path("verdict").asText()).isEqualTo("UNJUDGED");
    }

    @Test
    void requiresCompletePriorObservationsEvenWithoutExplicitTurnAssertions() {
        var c = fixture("dialogue", """
                {"app":{"answerEquals":"ok"}}
                """);
        c.withObject("/input").putArray("turns").add("第一问").add("第二问");
        var actual =
                (ObjectNode) readTree("""
                {"status":"COMPLETED","answer":"ok"}
                """);
        assertThat(scoring.score(c, actual, plan).path("verdict").asText()).isEqualTo("UNJUDGED");
        var prior = actual.putArray("priorTurns");
        prior.addObject().put("status", "COMPLETED");
        assertThat(scoring.score(c, actual, plan).path("verdict").asText()).isEqualTo("UNJUDGED");
        var second = prior.addObject().put("status", "INTERRUPTED");
        assertThat(scoring.score(c, actual, plan).path("verdict").asText()).isEqualTo("FAIL");
        second.put("status", "COMPLETED");
        assertThat(scoring.score(c, actual, plan).path("verdict").asText()).isEqualTo("PASS");
        prior.addObject().put("status", "COMPLETED");
        assertThat(scoring.score(c, actual, plan).path("verdict").asText()).isEqualTo("UNJUDGED");
    }

    @Test
    void matchesByCaseAndRepeatAndPreservesSampleSize() {
        JsonNode rules = readTree("""
           {"repeats":2,"rules":{"maxPassRateDrop":0.01}}
           """);
        JsonNode c = positive("a"), d = positive("b");
        JsonNode a = item(c, hits("A")), b = item(d, hits("A"));
        JsonNode a2 = item(c, hits("A")).put("repeatNo", 2),
                b2 = item(d, hits("A")).put("repeatNo", 2);
        JsonNode fail = item(c, hits("B")).put("repeatNo", 2);
        List<JsonNode> baseline = List.of(a, b, a2, b2);
        var report = scoring.compare(baseline, List.of(b2, b, a, fail), rules);
        assertThat(report.path("regressed").asInt()).isOne();
        assertThat(report.path("recommendation").asText()).isEqualTo("BLOCK");
        assertThat(report.at("/candidate/flipRate").asDouble()).isEqualTo(0.5);
        assertThat(report.at("/passRateDelta95/cases").asInt()).isEqualTo(2);
        assertThat(scoring.compare(baseline, List.of(b2, a, fail), rules)
                        .path("recommendation")
                        .asText())
                .isEqualTo("REVIEW");
    }

    @Test
    void citationCoverageUsesObservedIdsAndRejectsMissingRequiredCitations() {
        var c = positive("a");
        c.withObject("/expected").putObject("app").put("requireCitation", true);
        var obs = (ObjectNode) hits("A");
        assertThat(scoring.score(c, obs, plan).path("verdict").asText()).isEqualTo("UNJUDGED");
        var ids = obs.putArray("citedSegmentIds");
        JsonNode empty = scoring.score(c, obs, plan);
        assertThat(empty.path("verdict").asText()).isEqualTo("FAIL");
        assertThat(empty.at("/metrics/citationCoverage").asDouble(-1)).isZero();
        ids.add("A").add("wrong");
        JsonNode cited = scoring.score(c, obs, plan);
        assertThat(cited.at("/metrics/citationCoverage").asDouble()).isOne();
        assertThat(cited.at("/metrics/citationAccuracy").asDouble()).isEqualTo(0.5);
    }

    @Test
    void contradictoryAnswerAndInvalidIndexAreNotCorrectRefusals() {
        var c = fixture(
                "a",
                """
         {"retrieval":{"mode":"UNANSWERABLE"},"app":{"answerExcludes":["available"]}}
         """);
        ObjectNode obs = (ObjectNode) hits();
        obs.put("answer", "available").putObject("outputs").put("decision", "UNKNOWN");
        var decision = scoring.score(c, obs, plan);
        assertThat(decision.at("/metrics/refusalRate").asDouble(-1)).isZero();
        assertThat(decision.at("/metrics/noAnswerRejectionRate").asDouble()).isOne();
        obs.put("retrievalError", "index unavailable");
        var result = scoring.score(c, obs, readTree("""
          {"targetType":"RAG"}
          """));
        assertThat(result.path("verdict").asText()).isEqualTo("UNJUDGED");
        assertThat(result.at("/metrics/noAnswerRejectionRate").isMissingNode()).isTrue();
    }

    @Test
    void recordsNearestRankLatencyAndSeparatesJudgeUsageFromTargetUsage() {
        var a = (ObjectNode) hits("A");
        var b = (ObjectNode) hits("A");
        a.put("latencyMs", 100).put("tokens", 200).putObject("judge").put("tokens", 25);
        b.put("latencyMs", 300).put("tokens", 100);
        var report = scoring.summarize(List.of(item(positive("a"), a), item(positive("b"), b)), plan);
        assertThat(report.path("tokens").asLong()).isEqualTo(300);
        assertThat(report.path("judgeTokens").asLong()).isEqualTo(25);
        assertThat(report.path("p50Ms").asDouble()).isEqualTo(100);
        assertThat(report.path("p95Ms").asDouble()).isEqualTo(300);
    }

    @Test
    void enforcesAbsoluteAndRelativeGatesAndDoesNotPassWithoutConfiguredTolerance() {
        JsonNode c = positive("a");
        List<JsonNode> baseline = List.of(item(c, hits("A")));
        List<JsonNode> candidate = List.of(item(c, hits("B")));
        assertThat(scoring.summarize(candidate, plan).path("recommendation").asText())
                .isEqualTo("REVIEW");
        var thresholds = plan.<ObjectNode>deepCopy();
        ObjectNode rules =
                thresholds.putObject("rules").put("minRecallAtK", 0.9).put("maxRecallDrop", 0.05);
        scoring.validateRules(rules);
        assertThat(scoring.summarize(candidate, thresholds)
                        .path("recommendation")
                        .asText())
                .isEqualTo("BLOCK");
        rules.remove("minRecallAtK");
        assertThat(scoring.compare(baseline, candidate, thresholds)
                        .path("recommendation")
                        .asText())
                .isEqualTo("BLOCK");
        rules.put("minCases", 2);
        assertThat(scoring.summarize(baseline, thresholds)
                        .path("recommendation")
                        .asText())
                .isEqualTo("REVIEW");
    }

    @Test
    void unconfiguredBusinessChecksAreNeverAnAutomaticPass() {
        var c = fixture("a", """
         {"app":{"status":"SUCCEEDED","referenceAnswer":"example"}}
         """);
        assertThat(item(c, hits("a")).at("/score/verdict").asText()).isEqualTo("UNJUDGED");
    }

    @Test
    void rejectsBadLabelsUnsafeSchemasAndUnknownRules() {
        for (String expected : List.of(
                """
                {"retrieval":{"mode":"ANSWERABLE","evidenceIds":[]}}
                """,
                """
                {"retrieval":{"mode":"UNANSWERABLE","evidenceIds":["x"]}}
                """,
                """
                {"app":{"outputEquals":{"badPointer":null}}}
                """,
                """
                {"app":{"outputSchema":{"$ref":"https://example.invalid/schema"}}}
                """,
                """
                {"app":{"outputSchema":{"type":"unknown"}}}
                """,
                """
                {"app":{"answerContians":["typo"]}}
                """)) {
            assertThatThrownBy(() -> scoring.validate(fixture("a", expected)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> scoring.validateRules(readTree("{\"minPassRate\":1.25}")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scoring.validateRules(readTree("{\"ignoreErrors\":true}")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
