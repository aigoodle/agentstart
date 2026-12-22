package io.aigoodle.evaluation.scoring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.knowledge.eval.RetrievalRanking;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** A ranking is always one actual retrieval, never a concatenation of unrelated top-K lists. */
final class RetrievalScoring {
    static final List<String> RANKING = List.of("hitAtK", "recallAtK", "precisionAtK", "mrr", "ndcgAtK");
    static final List<String> NEGATIVE = List.of("noAnswerRejectionRate", "falseRetrievalRate");

    private RetrievalScoring() {}

    static void evaluate(CaseScore score, JsonNode retrieval, JsonNode actual, JsonNode plan, boolean ragOnly) {
        String mode = retrieval.path("mode").asText();
        boolean positive = mode.equals("ANSWERABLE");
        boolean negative = mode.equals("UNANSWERABLE");
        if (!positive && !negative) return;
        if (actual.hasNonNull("retrievalError") || (ragOnly && !ApplicationScoring.successful(actual.path("status")))) {
            score.check("retrieved", "retrieved", null, "检索未完成");
            return;
        }

        int k = plan.path("topK").asInt(5);
        if (k <= 0) throw new IllegalArgumentException("topK 必须大于 0");
        ObjectNode metrics = score.metrics;
        String selectedNode =
                retrieval.path("nodeKey").asText(plan.path("retrievalNodeId").asText(""));
        JsonNode groups = actual.path("retrievals");
        JsonNode hits = actual.path("retrieved");
        boolean skipped = false;
        if (!ragOnly && groups.isArray()) {
            JsonNode selected = null;
            boolean ambiguous = false;
            for (JsonNode group : groups) {
                if (!selectedNode.isBlank()
                        && !selectedNode.equals(group.path("nodeKey").asText())
                        && !selectedNode.equals(group.path("nodeId").asText())) continue;
                if (selected != null) {
                    ambiguous = true;
                    break;
                }
                selected = group;
            }
            skipped = selected == null;
            metrics.put("nodeCoverage", skipped ? 0 : 1);
            if (skipped) {
                score.check("retrievalNode", selectedNode, false, "未执行预期的检索节点");
                if (!positive) return;
                hits = JsonNodeFactory.instance.arrayNode();
            } else if (ambiguous) {
                score.check("retrievalNode", selectedNode, null, "无法确定唯一检索节点");
                return;
            } else {
                hits = selected.path("retrieved");
            }
        } else if (!ragOnly && !selectedNode.isBlank()) {
            score.check("retrievalNode", selectedNode, null, "缺少节点检索记录");
            return;
        }

        if (!validIds(hits)) {
            score.check("retrieved", "retrieved", null, "缺少检索观测");
            return;
        }
        if (negative) {
            metrics.put("noAnswerRejectionRate", hits.isEmpty() ? 1 : 0);
            metrics.put("falseRetrievalRate", hits.isEmpty() ? 0 : 1);
            if (ragOnly) score.check("noAnswer", "retrieved", hits.isEmpty(), "无答案题返回了干扰项");
            return;
        }

        Set<String> relevant = new LinkedHashSet<>();
        retrieval.path("evidenceIds").forEach(id -> relevant.add(id.asText()));
        if (relevant.isEmpty()) throw new IllegalArgumentException("缺少相关分块 ID");
        List<String> ranked = new ArrayList<>();
        for (int i = 0; i < Math.min(k, hits.size()); i++)
            ranked.add(hits.get(i).asText());
        RetrievalRanking ranking = RetrievalRanking.compute(relevant, ranked, k);
        metrics.put("hitAtK", ranking.found().isEmpty() ? 0 : 1);
        metrics.put("recallAtK", ranking.recallAtK());
        metrics.put("precisionAtK", ranking.precisionAtK());
        metrics.put("mrr", ranking.reciprocalRank());
        metrics.put("ndcgAtK", ranking.ndcgAtK());
        relevant.stream().filter(id -> !ranking.found().contains(id)).forEach(score.missingEvidenceIds::add);
        if (ragOnly) {
            double min = plan.path("rules").path("caseRecallThreshold").asDouble(1);
            score.check("recallAtK", "retrieved", ranking.recallAtK() >= min, "未达到单题召回率阈值 " + min);
        } else if (!skipped) {
            // Only an application's actual output can provide citations.
            JsonNode citations = actual.path("citedSegmentIds");
            if (validIds(citations) && !citations.isEmpty()) {
                int correct = 0;
                for (JsonNode id : citations) if (relevant.contains(id.asText())) correct++;
                metrics.put("citationAccuracy", (double) correct / citations.size());
            }
        }
    }

    static boolean validIds(JsonNode ids) {
        if (!ids.isArray()) return false;
        for (JsonNode id : ids) if (!EvaluationContract.text(id)) return false;
        return true;
    }
}
