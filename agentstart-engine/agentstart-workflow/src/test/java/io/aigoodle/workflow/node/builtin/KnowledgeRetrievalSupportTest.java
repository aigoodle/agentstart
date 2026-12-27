package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.knowledge.retrieve.RetrievedSegment;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KnowledgeRetrievalSupportTest {

    @Test
    void normalizesDatasetIdsAndRendersQuery() {
        NodeDef node = knowledgeNode()
                .with("datasetIds", List.of(" dataset-a ", "", "dataset-a", "dataset-b"))
                .with("query", "Question: {{#sys.question#}}")
                .with("topK", 8);
        ExecutionContext context = ExecutionContext.start(Map.of("question", "Why?"), null, null);

        KnowledgeRetrievalConfiguration configuration = KnowledgeRetrievalConfiguration.from(node, context);

        assertThat(configuration.datasetIds()).containsExactly("dataset-a", "dataset-b");
        assertThat(configuration.retrievalRequest().getQuery()).isEqualTo("Question: Why?");
        assertThat(configuration.retrievalRequest().getTopK()).isEqualTo(8);
    }

    @Test
    void acceptsLegacySingleDatasetId() {
        KnowledgeRetrievalConfiguration configuration = KnowledgeRetrievalConfiguration.from(
                knowledgeNode().with("datasetIds", " dataset-a "), ExecutionContext.start(Map.of(), null, null));

        assertThat(configuration.datasetIds()).containsExactly("dataset-a");
        assertThat(configuration.retrievalRequest().getTopK()).isEqualTo(5);
    }

    @Test
    void readsDesignerDatasetsAndQuerySelector() {
        NodeDef node = knowledgeNode()
                .with(
                        "dataset",
                        Map.of(
                                "datasets",
                                List.of(
                                        Map.of("id", " dataset-a ", "name", "知识库"),
                                        Map.of("id", "dataset-a"),
                                        Map.of("id", "dataset-b"))))
                .with("queryVariableSelector", List.of("upstream", "question"));
        ExecutionContext context = ExecutionContext.start(Map.of("query", "default query"), null, null);
        context.getPool().put("upstream", "question", "selected question");

        KnowledgeRetrievalConfiguration configuration = KnowledgeRetrievalConfiguration.from(node, context);

        assertThat(configuration.datasetIds()).containsExactly("dataset-a", "dataset-b");
        assertThat(configuration.retrievalRequest().getQuery()).isEqualTo("selected question");
    }

    @Test
    void resolvesDynamicDatasetsInsteadOfStaleStaticSelection() {
        NodeDef node = knowledgeNode()
                .with("datasetIds", List.of("legacy"))
                .with(
                        "dataset",
                        Map.of(
                                "dynamic", true,
                                "dynamicVariableSelector", List.of("sys", "datasets"),
                                "datasets", List.of(Map.of("id", "stale"))));
        ExecutionContext context =
                ExecutionContext.start(Map.of("datasets", List.of("dynamic-a", "dynamic-b")), null, null);

        assertThat(KnowledgeRetrievalConfiguration.from(node, context).datasetIds())
                .containsExactly("dynamic-a", "dynamic-b");
        assertThat(KnowledgeRetrievalConfiguration.from(node, ExecutionContext.start(Map.of(), null, null))
                        .datasetIds())
                .isEmpty();
    }

    @Test
    void emptyDesignerSelectionDoesNotRestoreRemovedDatasets() {
        NodeDef node =
                knowledgeNode().with("datasetIds", List.of("stale")).with("dataset", Map.of("datasets", List.of()));

        assertThat(KnowledgeRetrievalConfiguration.from(node, ExecutionContext.start(Map.of(), null, null))
                        .datasetIds())
                .isEmpty();
    }

    @Test
    void intersectsLegacyAndDesignerFiltersAndRejectsMissingVariables() {
        NodeDef node = knowledgeNode()
                .with("metadataFilter", Map.of("source", "text"))
                .with(
                        "dataset",
                        Map.of(
                                "datasets", List.of("ds"),
                                "metadataFilter", "condition",
                                "metadataConditions",
                                        List.of(Map.of(
                                                "name",
                                                "page",
                                                "operator",
                                                "IS",
                                                "variableSelector",
                                                List.of("sys", "page")))));
        var context = ExecutionContext.start(Map.of("page", 5), null, null);
        assertThat(KnowledgeRetrievalConfiguration.from(node, context)
                        .retrievalRequest()
                        .getMetadataFilter())
                .containsExactlyInAnyOrderEntriesOf(Map.of("source", "text", "page", 5));
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> KnowledgeRetrievalConfiguration.from(node, ExecutionContext.start(Map.of(), null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mapsParentContextAndStableSegmentViews() {
        RetrievedSegment first = RetrievedSegment.builder()
                .content("child one")
                .parentContent("parent context")
                .documentId("document-1")
                .score(0.9)
                .build();
        RetrievedSegment second =
                RetrievedSegment.builder().content("child two").score(0.7).build();

        NodeResult result = KnowledgeRetrievalResultMapper.map(List.of(first, second));

        assertThat(result.getOutputs().get("result")).isEqualTo("parent context\n\n---\n\nchild two");
        assertThat(segmentViews(result).get(0))
                .containsEntry("content", "child one")
                .containsEntry("score", 0.9)
                .containsEntry("documentId", "document-1");
        assertThat(segmentViews(result).get(1)).containsEntry("documentId", "");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> segmentViews(NodeResult result) {
        return (List<Map<String, Object>>) result.getOutputs().get("segments");
    }

    private static NodeDef knowledgeNode() {
        return NodeDef.of("knowledge", NodeType.KNOWLEDGE_RETRIEVAL);
    }
}
