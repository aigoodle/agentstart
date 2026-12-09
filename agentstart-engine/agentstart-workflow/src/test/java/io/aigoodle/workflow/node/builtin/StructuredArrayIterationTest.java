package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.graph.EdgeDef;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StructuredArrayIterationTest {
    private final WorkflowEngine childEngine = new WorkflowEngine(new NodeExecutorRegistry(List.of(
            new StartNodeExecutor(),
            new EndNodeExecutor(),
            new TemplateTransformNodeExecutor(),
            new IfElseNodeExecutor())));

    @Test
    void iteratesLlmArrayAndCollectsTypedEndFieldInInputOrder() {
        ExecutionContext context = ExecutionContext.start(Map.of(), null, null);
        context.getPool()
                .putAll(
                        "llm",
                        LlmStructuredOutputMapper.map("[{\"name\":\"Alice\"},{\"name\":\"Bob\"}]")
                                .getOutputs());
        var node = designerNode();
        var result = new IterationNodeExecutor(() -> childEngine).execute(node, context);
        assertThat(result.isFailed()).isFalse();
        assertThat(result.getOutputs().get("result")).isEqualTo(List.of("0: Alice", "1: Bob"));
    }

    @Test
    void acceptsNestedArrayAndReturnsEmptyArrayForEmptyInput() {
        ExecutionContext context = ExecutionContext.start(Map.of(), null, null);
        context.getPool()
                .putAll("llm", LlmStructuredOutputMapper.map("{\"records\":[]}").getOutputs());
        var result = new IterationNodeExecutor(() -> childEngine)
                .execute(designerNode().with("iteratorVariableSelector", List.of("llm", "struct", "records")), context);
        assertThat(result.getOutputs().get("result")).isEqualTo(List.of());
    }

    @Test
    void rejectsObjectsInsteadOfSilentlyIteratingTheirProperties() {
        ExecutionContext context = ExecutionContext.start(Map.of(), null, null);
        context.getPool().put("llm", "struct", Map.of("name", "Alice"));
        var result = new IterationNodeExecutor(() -> childEngine).execute(designerNode(), context);
        assertThat(result.isFailed()).isTrue();
        assertThat(result.getError()).contains("must resolve to a list");
    }

    @Test
    void evaluatesIfElseIndependentlyForEveryStructuredItem() {
        WorkflowGraph child = new WorkflowGraph()
                .addNode(NodeDef.of("1", NodeType.START))
                .addNode(NodeDef.of("branch", NodeType.IF_ELSE)
                        .with(
                                "conditions",
                                List.of(Map.of(
                                        "variableSelector",
                                        List.of("1", "item", "score"),
                                        "operator",
                                        ">=",
                                        "value",
                                        "60"))))
                .addNode(NodeDef.of("pass", NodeType.END)
                        .with("output", List.of(Map.of("name", "result", "value", "pass"))))
                .addNode(NodeDef.of("fail", NodeType.END)
                        .with("output", List.of(Map.of("name", "result", "value", "fail"))))
                .addEdge(EdgeDef.of("1", "branch"))
                .addEdge(EdgeDef.of("branch", "pass", "true"))
                .addEdge(EdgeDef.of("branch", "fail", "false"));
        ExecutionContext context = ExecutionContext.start(Map.of(), null, null);
        context.getPool()
                .putAll(
                        "llm",
                        LlmStructuredOutputMapper.map("[{\"score\":40},{\"score\":90}]")
                                .getOutputs());
        var node = designerNode().with("subGraph", child).with("outputField", "result");
        var result = new IterationNodeExecutor(() -> childEngine).execute(node, context);
        assertThat(result.isFailed()).isFalse();
        assertThat(result.getOutputs().get("result")).isEqualTo(List.of("fail", "pass"));
    }

    @Test
    void inlineIfAndElseCanRejoinTheSamePerItemResult() {
        WorkflowGraph child = new WorkflowGraph()
                .addNode(NodeDef.of("1", NodeType.START))
                .addNode(NodeDef.of("branch", NodeType.IF_ELSE)
                        .with(
                                "cases",
                                List.of(Map.of(
                                        "id",
                                        "yes",
                                        "logicalOperator",
                                        "and",
                                        "conditions",
                                        List.of(Map.of(
                                                "variableSelector",
                                                List.of("1", "item", "score"),
                                                "operator",
                                                ">=",
                                                "value",
                                                "60"))))))
                .addNode(NodeDef.of("end", NodeType.END)
                        .with("output", List.of(Map.of("name", "result", "variableSelector", List.of("1", "item")))))
                .addEdge(EdgeDef.of("1", "branch"))
                .addEdge(EdgeDef.of("branch", "end", "yes"))
                .addEdge(EdgeDef.of("branch", "end", "false"));
        ExecutionContext context = ExecutionContext.start(Map.of(), null, null);
        context.getPool()
                .putAll(
                        "llm",
                        LlmStructuredOutputMapper.map("[{\"score\":40},{\"score\":90}]")
                                .getOutputs());
        var result = new IterationNodeExecutor(() -> childEngine)
                .execute(designerNode().with("subGraph", child).with("outputField", "result"), context);
        assertThat(result.isFailed()).isFalse();
        assertThat(result.getOutputs().get("result")).isEqualTo(List.of(Map.of("score", 40), Map.of("score", 90)));
    }

    private static NodeDef designerNode() {
        WorkflowGraph child = new WorkflowGraph()
                .addNode(NodeDef.of("1", NodeType.START))
                .addNode(NodeDef.of("2", NodeType.TEMPLATE_TRANSFORM)
                        .with("template", "{{#1.index#}}: {{#1.item.name#}}"))
                .addNode(NodeDef.of("3", NodeType.END)
                        .with("output", List.of(Map.of("name", "line", "variableSelector", List.of("2", "output")))))
                .addEdge(EdgeDef.of("1", "2"))
                .addEdge(EdgeDef.of("2", "3"));
        return NodeDef.of("iteration", NodeType.ITERATION)
                .with("iteratorVariableSelector", List.of("llm", "struct"))
                .with("subGraph", child)
                .with("outputKey", "result")
                .with("outputField", "line")
                .with("errorMode", "terminate");
    }
}
