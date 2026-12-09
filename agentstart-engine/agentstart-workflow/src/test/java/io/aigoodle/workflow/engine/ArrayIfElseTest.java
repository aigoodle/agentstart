package io.aigoodle.workflow.engine;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.workflow.graph.EdgeDef;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.node.builtin.EndNodeExecutor;
import io.aigoodle.workflow.node.builtin.IfElseNodeExecutor;
import io.aigoodle.workflow.node.builtin.StartNodeExecutor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class ArrayIfElseTest {
    @Test
    void dispatchesEachItemAlongExistingBranchesAndKeepsInputOrder() {
        var calls = new CopyOnWriteArrayList<String>();
        WorkflowEngine engine = engine(calls);
        var result = engine.run(
                graph(),
                Map.of(
                        "records",
                        List.of(
                                Map.of("name", "A", "score", 90), Map.of("name", "B", "score", 20),
                                Map.of("name", "C", "score", 80), Map.of("name", "D", "score", 70))),
                null);
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).containsExactly("yes:A:0", "no:B:1", "yes:C:2", "yes:D:3");
        assertThat(result.output("value")).isEqualTo(List.of("yes:A:0", "no:B:1", "yes:C:2", "yes:D:3"));
        assertThat(result.getSteps().stream().filter(step -> step.getNodeType() == NodeType.CODE))
                .allSatisfy(step -> {
                    assertThat(step.getIterationNodeId()).isEqualTo("if");
                    assertThat(step.getIterationIndex()).isNotNull();
                });
    }

    @Test
    void emptyInputDoesNotDispatchDownstreamNodes() {
        var calls = new CopyOnWriteArrayList<String>();
        var result = engine(calls).run(graph(), Map.of("records", List.of()), null);
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).isEmpty();
        assertThat(result.output("value")).isEqualTo(List.of());
    }

    @Test
    void rejectsNonArrayInputWithoutCallingAnyAction() {
        var calls = new CopyOnWriteArrayList<String>();
        var result = engine(calls).run(graph(), Map.of("records", Map.of("name", "A")), null);
        assertThat(result.isSuccess()).isFalse();
        assertThat(calls).isEmpty();
    }

    @Test
    void ordinaryIfElseKeepsSingleDispatchBehavior() {
        var calls = new CopyOnWriteArrayList<String>();
        WorkflowGraph graph = graph();
        graph.node("if")
                .with("iterationEnabled", false)
                .with(
                        "conditions",
                        List.of(Map.of("variableSelector", List.of("sys", "flag"), "operator", "IS", "value", "yes")));
        var result = engine(calls).run(graph, Map.of("flag", "yes"), null);
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).hasSize(1);
    }

    @Test
    void waitsForSharedUpstreamDataAndPreservesInheritedReferences() {
        var calls = new CopyOnWriteArrayList<String>();
        var graph = graph().addNode(NodeDef.of("prefix", NodeType.CODE))
                .addEdge(EdgeDef.of("start", "prefix"))
                .addEdge(EdgeDef.of("prefix", "yesEnd"));
        graph.node("yesEnd")
                .with(
                        "output",
                        List.of(
                                Map.of("name", "value", "variableSelector", List.of("yes", "value")),
                                Map.of("name", "prefix", "value", "{{#prefix.token#}}")));
        var result = engine(calls).run(graph, Map.of("records", List.of(Map.of("name", "A", "score", 90))), null);
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(result.output("prefix")).isEqualTo(List.of("ready"));
        assertThat(calls).containsExactly("yes:A:0");
    }

    @Test
    void resumesAfterCompletedItemsWithoutReplayingTheirActions() {
        var calls = new CopyOnWriteArrayList<String>();
        var state = new WorkflowResumeState(
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of("if", Map.of("nextIndex", 1, "results", List.of(Map.of("value", "yes:A:0")))));
        var result = engine(calls)
                .run(
                        graph(),
                        Map.of("records", List.of(Map.of("name", "A", "score", 90), Map.of("name", "B", "score", 80))),
                        null,
                        null,
                        null,
                        null,
                        WorkflowRunOptions.defaults(),
                        state,
                        WorkflowExecutionObserver.NOOP);
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).containsExactly("yes:B:1");
        assertThat(result.output("value")).isEqualTo(List.of("yes:A:0", "yes:B:1"));
    }

    @Test
    void stopsAtFailedItemAndReportsItsIndex() {
        var calls = new CopyOnWriteArrayList<String>();
        var result = engine(calls)
                .run(
                        graph(),
                        Map.of(
                                "records",
                                List.of(
                                        Map.of("name", "A", "score", 90),
                                        Map.of("name", "FAIL", "score", 90),
                                        Map.of("name", "C", "score", 90))),
                        null);
        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getError()).contains("index 1");
        assertThat(calls).hasSize(2);
    }

    @Test
    void explicitRouterTimeoutCancelsItsCurrentItemWithoutDispatchingTheNext() {
        var calls = new CopyOnWriteArrayList<String>();
        var graph = graph();
        graph.node("if").with("timeoutMillis", 80);
        var result = engine(calls)
                .run(
                        graph,
                        Map.of(
                                "records",
                                List.of(Map.of("name", "BLOCK", "score", 90), Map.of("name", "B", "score", 90))),
                        null);
        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getError()).contains("deadline");
        assertThat(calls).hasSize(1);
    }

    private static WorkflowEngine engine(List<String> calls) {
        NodeExecutor action = new NodeExecutor() {
            public NodeType type() {
                return NodeType.CODE;
            }

            public NodeResult execute(NodeDef node, io.aigoodle.workflow.node.ExecutionContext context) {
                if ("prefix".equals(node.getId())) return NodeResult.of("token", "ready");
                var item = context.getPool().get("if.item");
                String name = item instanceof Map<?, ?> map ? String.valueOf(map.get("name")) : "single";
                String value =
                        node.getId() + ":" + name + ":" + context.getPool().get("if.index");
                calls.add(value);
                if ("BLOCK".equals(name)) {
                    try {
                        Thread.sleep(10_000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        context.throwIfCancelled();
                    }
                }
                if ("FAIL".equals(name)) return NodeResult.failure("action failed");
                return NodeResult.of("value", value);
            }
        };
        return new WorkflowEngine(new NodeExecutorRegistry(
                List.of(new StartNodeExecutor(), new IfElseNodeExecutor(), new EndNodeExecutor(), action)));
    }

    private static WorkflowGraph graph() {
        return new WorkflowGraph()
                .addNode(NodeDef.of("start", NodeType.START))
                .addNode(NodeDef.of("if", NodeType.IF_ELSE)
                        .with("iterationEnabled", true)
                        .with("iterationVariableSelector", List.of("start", "records"))
                        .with(
                                "conditions",
                                List.of(Map.of(
                                        "variableSelector",
                                        List.of("if", "item", "score"),
                                        "operator",
                                        ">=",
                                        "value",
                                        "60"))))
                .addNode(NodeDef.of("yes", NodeType.CODE))
                .addNode(NodeDef.of("no", NodeType.CODE))
                .addNode(NodeDef.of("yesEnd", NodeType.END)
                        .with("output", List.of(Map.of("name", "value", "variableSelector", List.of("yes", "value")))))
                .addNode(NodeDef.of("noEnd", NodeType.END)
                        .with("output", List.of(Map.of("name", "value", "variableSelector", List.of("no", "value")))))
                .addEdge(EdgeDef.of("start", "if"))
                .addEdge(EdgeDef.of("if", "yes", "true"))
                .addEdge(EdgeDef.of("if", "no", "false"))
                .addEdge(EdgeDef.of("yes", "yesEnd"))
                .addEdge(EdgeDef.of("no", "noEnd"));
    }
}
