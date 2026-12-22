package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StartNodeExecutorTest {
    @Test
    void extractsDataWithoutStringifyingFilesObjectsBooleansOrNumbers() {
        var files = List.of(Map.of("artifactId", "file-1", "kind", "image"));
        var data = Map.<String, Object>of(
                "attachments",
                files,
                "count",
                2,
                "enabled",
                false,
                "parameters",
                Map.of("ratio", "16:9", "style", "商业摄影", "undeclared", "hidden"));
        var input = Map.<String, Object>of("data", data);
        var context = ExecutionContext.start(input, "conversation", null);
        var start = NodeDef.of("start", NodeType.START)
                .with(
                        "variables",
                        List.of(Map.of("name", "attachments"), Map.of("name", "ratio"), Map.of("name", "style")));
        var output = new StartNodeExecutor().execute(start, context).getOutputs();
        assertThat(output)
                .containsAllEntriesOf(data)
                .containsEntry("data", data)
                .containsEntry("ratio", "16:9")
                .containsEntry("style", "商业摄影")
                .doesNotContainKey("undeclared");
        assertThat(context.getPool().get("sys.attachments")).isSameAs(files);
        assertThat(context.getPool().get("var.ratio")).isEqualTo("16:9");
        context.getPool().putAll("start", output);
        var gateway = org.mockito.Mockito.mock(io.aigoodle.connector.execution.ConnectorExecutionGateway.class);
        org.mockito.Mockito.when(gateway.execute(org.mockito.ArgumentMatchers.any()))
                .thenReturn(io.aigoodle.connector.execution.ConnectorResult.success(Map.of("ok", true)));
        var connector = NodeDef.of("image", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate")
                .with("inputs", Map.of("referenceImages", "{{#start.attachments#}}", "size", "{{#sys.ratio#}}"));
        new ConnectorNodeExecutor(gateway).execute(connector, context);
        var captured =
                org.mockito.ArgumentCaptor.forClass(io.aigoodle.connector.execution.ConnectorExecutionRequest.class);
        org.mockito.Mockito.verify(gateway).execute(captured.capture());
        assertThat(captured.getValue().arguments())
                .containsEntry("referenceImages", files)
                .containsEntry("size", "16:9");
        assertThat(input).containsOnlyKeys("data");
    }

    @Test
    void explicitInputsWinAndTrustedSystemVariablesArePreserved() {
        var context = ExecutionContext.start(
                Map.of(
                        "ratio",
                        "1:1",
                        "user_id",
                        "client",
                        "parameters",
                        Map.of("ratio", "16:9"),
                        "data",
                        Map.of("ratio", "4:3", "tenant_id", "client-tenant")),
                "conversation",
                null);
        context.getPool().setSystem("user_id", "trusted-user");
        context.getPool().setSystem("tenant_id", "trusted-tenant");
        var start = NodeDef.of("start", NodeType.START).with("variables", List.of(Map.of("name", "ratio")));
        var output = new StartNodeExecutor().execute(start, context).getOutputs();
        assertThat(output).containsEntry("ratio", "1:1");
        assertThat(context.getPool().get("sys.ratio")).isEqualTo("1:1");
        assertThat(context.getPool().get("sys.user_id")).isEqualTo("trusted-user");
        assertThat(context.getPool().get("sys.tenant_id")).isEqualTo("trusted-tenant");
    }

    @Test
    void emptyAndNullValuesRemainExplicitAndDoNotUseFallbacks() {
        var input = new java.util.HashMap<String, Object>();
        input.put("attachments", List.of());
        input.put("ratio", null);
        input.put("parameters", Map.of("ratio", "16:9"));
        var context = ExecutionContext.start(input, "conversation", null);
        var start = NodeDef.of("start", NodeType.START).with("variables", List.of(Map.of("name", "ratio")));
        assertThat(new StartNodeExecutor().execute(start, context).getOutputs())
                .containsEntry("attachments", List.of())
                .containsEntry("ratio", null);
    }
}
