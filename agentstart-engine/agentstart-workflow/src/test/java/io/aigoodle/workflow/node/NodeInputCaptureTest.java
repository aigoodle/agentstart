package io.aigoodle.workflow.node;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.builtin.EndNodeExecutor;
import io.aigoodle.workflow.node.builtin.StartNodeExecutor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class NodeInputCaptureTest {
    @Test
    void defaultInputsResolveOnlyCurrentNodeParameters() {
        var context = ExecutionContext.start(Map.of("used", "实际值", "unused", "无关内容"), null, null);
        var node = NodeDef.of("current", NodeType.TEMPLATE_TRANSFORM)
                .with("label", "UI label")
                .with("output", List.of(Map.of("name", "text")))
                .with("template", "使用 {{#sys.used#}}")
                .with("variableSelector", List.of("sys", "used"));

        assertThat(NodeInputCapture.parameters(node, context))
                .containsExactlyInAnyOrderEntriesOf(Map.of("template", "使用 实际值", "variableSelector", "实际值"));
    }

    @Test
    void scopesRestorePreviousReceiverAndCleanUpAfterFailure() {
        var outer = new AtomicReference<Map<String, Object>>();
        var inner = new AtomicReference<Map<String, Object>>();
        try (var capture = NodeInputCapture.open(outer::set)) {
            try (var nested = NodeInputCapture.open(inner::set)) {
                NodeInputCapture.record(Map.of("nested", true));
            }
            NodeInputCapture.record(Map.of("outer", true));
        }
        NodeInputCapture.record(Map.of("shouldNotLeak", true));
        assertThat(outer.get()).containsOnlyKeys("outer");
        assertThat(inner.get()).containsOnlyKeys("nested");
    }

    @Test
    void parallelNodesCaptureIndependentActualInputsIncludingFailedNodes() {
        var both = new CountDownLatch(2);
        NodeExecutor work = new NodeExecutor() {
            public NodeType type() {
                return NodeType.TEMPLATE_TRANSFORM;
            }

            public NodeResult execute(NodeDef node, ExecutionContext context) {
                NodeInputCapture.record(Map.of("request", node.getId()));
                both.countDown();
                try {
                    if (!both.await(2, TimeUnit.SECONDS))
                        throw new IllegalStateException("parallel nodes did not start");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                return "left".equals(node.getId()) ? NodeResult.empty() : NodeResult.failure("failed request");
            }
        };
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("left", NodeType.TEMPLATE_TRANSFORM));
        graph.addNode(NodeDef.of("right", NodeType.TEMPLATE_TRANSFORM));
        graph.addNode(NodeDef.of("end", NodeType.END));
        for (String id : List.of("left", "right")) {
            graph.addEdge(EdgeDef.of("start", id));
            graph.addEdge(EdgeDef.of(id, "end"));
        }
        var engine = new WorkflowEngine(
                new NodeExecutorRegistry(List.of(new StartNodeExecutor(), work, new EndNodeExecutor())));
        var result = engine.run(graph, Map.of("unrelated", "大段上下文"), null);

        for (String id : List.of("left", "right")) {
            var step = result.getSteps().stream()
                    .filter(value -> id.equals(value.getNodeId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(step.getInputs()).containsExactlyInAnyOrderEntriesOf(Map.of("request", id));
        }
    }
}
