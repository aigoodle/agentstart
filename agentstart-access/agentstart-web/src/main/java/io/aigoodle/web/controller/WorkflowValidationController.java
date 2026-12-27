package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.web.dto.WorkflowSaveRequest;
import io.aigoodle.workflow.engine.WorkflowCompiler;
import io.aigoodle.workflow.entity.WorkflowEntity;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Compile-only authoring endpoint: no persistence, model calls or node execution. */
@RestController
@ConditionalOnBean(WorkflowService.class)
public class WorkflowValidationController {
    private final WorkflowService workflows;
    private final WorkflowCompiler compiler;

    public WorkflowValidationController(WorkflowService workflows, WorkflowCompiler compiler) {
        this.compiler = compiler;
        this.workflows = workflows;
    }

    @PostMapping("/workflows/validate")
    public ApiResponse<Map<String, Object>> validate(@RequestBody WorkflowSaveRequest request) {
        if (request.getGraph() == null || request.getGraph().isNull()) {
            return ApiResponse.error("graph_required", "Field 'graph' is required for validation");
        }
        // Reuse the runtime codec (designer aliases and legacy duplicate-edge normalization).
        WorkflowEntity definition = new WorkflowEntity();
        definition.setGraph(request.getGraph());
        WorkflowGraph graph = compiler.compile(workflows.graphOf(definition));
        return ApiResponse.ok(Map.of(
                "valid", true,
                "nodeCount", graph.getNodes().size(),
                "edgeCount", graph.getEdges().size()));
    }
}
