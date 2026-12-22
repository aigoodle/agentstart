package io.aigoodle.workflow.node.builtin;

import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;

/**
 * Seeds the run's inputs as this node's outputs so downstream nodes can reference
 * them via {@code {{#start.field#}}}.
 */
public class StartNodeExecutor implements NodeExecutor {

    @Override
    public NodeType type() {
        return NodeType.START;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        var inputs = new java.util.LinkedHashMap<>(context.getInputs());
        // Chat requests already unwrap data; direct workflow callers may retain the envelope.
        if (inputs.get("data") instanceof java.util.Map<?, ?> data) {
            data.forEach((key, value) -> {
                if (key instanceof String name && !inputs.containsKey(name)) inputs.put(name, value);
            });
        }
        // Submission parameters are nested. Expose only declared names as aliases,
        // keeping the original object and giving explicit top-level inputs precedence.
        if (inputs.get("parameters") instanceof java.util.Map<?, ?> parameters) {
            for (var variable : node.getMapList("variables")) {
                if (variable.get("name") instanceof String name
                        && !name.isBlank()
                        && !inputs.containsKey(name)
                        && parameters.containsKey(name)) {
                    inputs.put(name, parameters.get(name));
                }
            }
        }
        inputs.forEach((name, value) -> {
            if (!context.getInputs().containsKey(name)) {
                context.getInputs().put(name, value);
                if (!context.getPool().namespace("sys").containsKey(name))
                    context.getPool().setSystem(name, value);
                if (!context.getPool().namespace("var").containsKey(name))
                    context.getPool().put("var", name, value);
            }
        });
        io.aigoodle.workflow.node.NodeInputCapture.record(inputs);
        NodeResult result = NodeResult.empty();
        inputs.forEach(result::output);
        return result;
    }
}
