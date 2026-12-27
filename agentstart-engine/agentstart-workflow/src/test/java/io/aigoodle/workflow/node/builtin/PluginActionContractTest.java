package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.connector.*;
import io.aigoodle.connector.provider.ConnectorProvider;
import io.aigoodle.connector.registry.ConnectorRegistry;
import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.graph.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PluginActionContractTest {
    private final WorkflowEngine engine;
    private final NodeDef action = NodeDef.of("process", NodeType.CONNECTOR)
            .with("provider", "plugin")
            .with("connectorId", "demo")
            .with("actionId", "run")
            .with("workflowNodeId", "entry")
            .with("workflowAsync", false)
            .with("inputs", Map.of("query", "test"));

    PluginActionContractTest() {
        var provider = mock(ConnectorProvider.class);
        when(provider.type()).thenReturn("plugin");
        var definition = new ConnectorActionDefinition(
                "run",
                null,
                null,
                """
                {"type":"object","required":["query"],"properties":{"query":{"title":"查询词"}}}
                """,
                null,
                true,
                null,
                null,
                Map.of("executionMode", "ASYNC"));
        when(provider.discover())
                .thenReturn(List.of(new ConnectorDefinition(
                        new ConnectorKey("plugin", "demo"),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of(definition),
                        null,
                        null,
                        null)));
        var registry = new ConnectorRegistry(List.of(provider));
        var executor = new ConnectorNodeExecutor(null, null, null, registry);
        engine = new WorkflowEngine(new NodeExecutorRegistry(List.of(executor)));
    }

    private WorkflowGraph graph(NodeDef node) {
        return new WorkflowGraph()
                .addNode(NodeDef.of("start", NodeType.START))
                .addNode(node)
                .addNode(NodeDef.of("end", NodeType.END))
                .addEdge(EdgeDef.of("start", node.getId()))
                .addEdge(EdgeDef.of(node.getId(), "end"));
    }

    @Test
    void validatesBindingsWithoutExecutingAndAllowsMappedVariables() {
        engine.validate(graph(action));
        action.with("inputs", Map.of());
        assertThatThrownBy(() -> engine.validate(graph(action))).hasMessageContaining("查询词");
        action.with("inputField", "query").with("inputText", "{{#start.text#}}");
        engine.validate(graph(action));
        action.with("actionId", "gone");
        assertThatThrownBy(() -> engine.validate(graph(action))).hasMessageContaining("功能已下线");
    }

    @Test
    void ignoresClientAsyncFlagInNestedAndArrayBranchesEvenUsingGenericConnector() {
        var nested = graph(NodeDef.of("items", NodeType.ITERATION).with("subGraph", graph(action)));
        assertThatThrownBy(() -> engine.validate(nested)).hasMessageContaining("异步插件");
        action.getData().remove("workflowNodeId");
        var branch = NodeDef.of("items", NodeType.IF_ELSE)
                .with("iterationEnabled", true)
                .with("iterationVariableSelector", List.of("start", "list"));
        var flow = graph(action).addNode(branch);
        flow.getEdges().removeFirst();
        flow.addEdge(EdgeDef.of("start", "items")).addEdge(EdgeDef.of("items", "process", "true"));
        assertThatThrownBy(() -> engine.validate(flow)).hasMessageContaining("异步插件");
    }
}
