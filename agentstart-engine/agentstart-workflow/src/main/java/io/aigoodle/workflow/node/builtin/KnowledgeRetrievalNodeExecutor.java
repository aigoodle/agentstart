package io.aigoodle.workflow.node.builtin;

import io.aigoodle.knowledge.retrieve.RetrievalRequest;
import io.aigoodle.knowledge.retrieve.RetrievedSegment;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import java.util.List;

/** Retrieves knowledge segments and exposes joined context plus source details. */
public class KnowledgeRetrievalNodeExecutor implements NodeExecutor {

    /** Allows a call-owned runner to intercept the ordered segments before public result mapping. */
    @FunctionalInterface
    public interface Lookup {
        List<RetrievedSegment> retrieve(
                NodeDef node, String tenantId, List<String> datasetIds, RetrievalRequest request);
    }

    private final Lookup lookup;

    public KnowledgeRetrievalNodeExecutor(KnowledgeService knowledgeService) {
        this((node, tenant, ids, request) -> knowledgeService.retrieve(tenant, ids, request));
    }

    private KnowledgeRetrievalNodeExecutor(Lookup lookup) {
        this.lookup = lookup;
    }

    public static KnowledgeRetrievalNodeExecutor withLookup(Lookup lookup) {
        return new KnowledgeRetrievalNodeExecutor(lookup);
    }

    public static List<String> staticDatasetIds(NodeDef node) {
        return KnowledgeRetrievalConfiguration.datasetIds(node, null);
    }

    @Override
    public NodeType type() {
        return NodeType.KNOWLEDGE_RETRIEVAL;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        KnowledgeRetrievalConfiguration configuration = KnowledgeRetrievalConfiguration.from(node, context);
        io.aigoodle.workflow.node.NodeInputCapture.record(java.util.Map.of(
                "query", configuration.retrievalRequest().getQuery(),
                "datasetIds", configuration.datasetIds(),
                "topK", configuration.retrievalRequest().getTopK()));
        if (!configuration.hasDatasets()) {
            return NodeResult.failure("Knowledge retrieval requires 'datasetIds'");
        }

        var observation = context.getObservationTracer()
                .start(
                        "knowledge.retrieve",
                        io.aigoodle.telemetry.api.RunType.retriever,
                        java.util.Map.of(
                                "query",
                                configuration.retrievalRequest().getQuery(),
                                "dataset_ids",
                                configuration.datasetIds(),
                                "top_k",
                                configuration.retrievalRequest().getTopK()),
                        java.util.Map.of());
        try (var scope = io.aigoodle.telemetry.api.ObservationContext.open(observation.context())) {
            List<RetrievedSegment> segments = context.withResourceTenant(() -> lookup.retrieve(
                    node, context.resourceTenant(), configuration.datasetIds(), configuration.retrievalRequest()));
            observation.outputs(java.util.Map.of(
                    "documents",
                    (segments == null ? java.util.List.<RetrievedSegment>of() : segments)
                            .stream()
                                    .map(segment -> {
                                        java.util.Map<String, Object> metadata = new java.util.LinkedHashMap<>();
                                        metadata.put("document_id", segment.getDocumentId());
                                        metadata.put("score", segment.getScore());
                                        return java.util.Map.of(
                                                "page_content",
                                                segment.contextText() == null ? "" : segment.contextText(),
                                                "metadata",
                                                metadata,
                                                "type",
                                                "Document");
                                    })
                                    .toList()));
            observation.success();
            return KnowledgeRetrievalResultMapper.map(segments);
        } catch (RuntimeException failure) {
            observation.failure(failure);
            throw failure;
        }
    }
}
