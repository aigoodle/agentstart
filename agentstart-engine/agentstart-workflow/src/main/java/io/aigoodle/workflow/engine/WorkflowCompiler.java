package io.aigoodle.workflow.engine;

import io.aigoodle.workflow.graph.WorkflowGraph;

/** Validates and prepares an immutable execution view of a workflow graph. */
public final class WorkflowCompiler {

    private final GraphValidator validator;

    public WorkflowCompiler() {
        this(new GraphValidator());
    }

    public WorkflowCompiler(GraphValidator validator) {
        this.validator = validator;
    }

    public WorkflowGraph compile(WorkflowGraph graph) {
        return compile(graph, java.util.Set.of());
    }

    public WorkflowGraph compile(WorkflowGraph graph, java.util.Set<String> inheritedNamespaces) {
        validator.validate(graph, inheritedNamespaces);
        graph.reindex();
        return graph;
    }
}
