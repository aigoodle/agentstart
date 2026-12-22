package io.aigoodle.web.controller;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.eval.RetrievalEvaluator;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagResult;
import io.aigoodle.rag.spi.RagPipeline;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DatasetRagOperationsControllerTest {
    @Test
    void marksLegacyMetricsAndNeverCreditsClientSuppliedCitations() {
        RagPipeline pipeline = request -> new RagResult(request.query(), null, List.of(), Map.of());
        KnowledgeService knowledge = new KnowledgeService(null, null, null, null, null, null) {
            @Override
            public DatasetEntity requireDataset(String tenant, String id) {
                assertThat(id).isEqualTo("dataset");
                return new DatasetEntity();
            }
        };
        var controller = new DatasetRagOperationsController(knowledge, null, new RetrievalEvaluator(), pipeline, null);
        var input = new DatasetRagOperationsController.EvaluationCaseRequest(
                "case", "q", Set.of("segment"), false, List.of("segment"));
        var request = new DatasetRagOperationsController.EvaluationRequest(
                "set",
                "data-v3",
                "test",
                1,
                List.of(input),
                Map.of("metricVersion", "retrieval.v2", "note", "retained"),
                RagPolicy.defaults());

        var report = controller.evaluate("dataset", request).getData();

        assertThat(report.datasetVersion()).isEqualTo("data-v3");
        assertThat(report.configuration())
                .containsEntry("metricVersion", "retrieval.v1")
                .containsEntry("citationAccuracyApplicable", "false")
                .containsEntry("note", "retained")
                .containsKey("warning");
        assertThat(report.cases().getFirst().citationAccuracy()).isNull();
        assertThat(report.metrics().citationAccuracy()).isZero();
    }
}
