package io.aigoodle.connector.tool;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.connector.*;
import io.aigoodle.connector.execution.*;
import io.aigoodle.tool.execution.ToolExecutionContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ConnectorToolDefinitionTest {
    @Test
    void agentPresetsReachThePluginConnectorAndExposeItsParameterWidgets() {
        var captured = new AtomicReference<ConnectorExecutionRequest>();
        ConnectorExecutionGateway gateway = request -> {
            captured.set(request);
            return ConnectorResult.success(Map.of("imageUrl", "artifact-url"));
        };
        var action = new ConnectorActionDefinition(
                "generate",
                "生成图片",
                "Generate",
                null,
                null,
                false,
                java.time.Duration.ofSeconds(180),
                ConnectorRiskLevel.WRITE,
                Map.of(
                        "uiSchema",
                        Map.of("fields", Map.of("model", Map.of("widget", "model-selector", "modelType", "IMAGE")))));
        var connector = new ConnectorDefinition(
                new ConnectorKey("plugin", "media.image"),
                "图片生成",
                "Generate",
                "1",
                ConnectorSource.NATIVE,
                null,
                "media",
                null,
                List.of(action),
                ConnectorTrustLevel.REVIEWED,
                null,
                Map.of());
        var tool = new ConnectorToolDefinition(connector, action, gateway);
        var registry = new io.aigoodle.tool.ToolRegistry(List.of(tool), List.of())
                .withArgumentPresets(Map.of(
                        tool.name(),
                        Map.of("model", Map.of("modelId", "fixed-image"), "size", "2K", "watermark", false)));
        var context = new ToolExecutionContext("run", "tenant", "owner", "conversation", Map.of());
        registry.execute(tool.name(), Map.of("prompt", "A poster", "size", "4K"), context);
        assertThat(captured.get().arguments())
                .containsEntry("prompt", "A poster")
                .containsEntry("size", "4K")
                .containsEntry("model", Map.of("modelId", "fixed-image"))
                .containsEntry("watermark", false);
        assertThat(captured.get().context().tenantId()).isEqualTo("tenant");
        assertThat(tool.metadata()).containsKey("uiSchema");
    }

    @Test
    void propagatesCallerContextAndAllowsMissingConversationId() {
        AtomicReference<ConnectorExecutionRequest> captured = new AtomicReference<>();
        ConnectorExecutionGateway gateway = request -> {
            captured.set(request);
            return ConnectorResult.success(Map.of("ok", true));
        };
        ConnectorActionDefinition action = new ConnectorActionDefinition(
                "send", "Send", "Send", null, null, false, null, ConnectorRiskLevel.WRITE, Map.of());
        ConnectorDefinition connector = new ConnectorDefinition(
                new ConnectorKey("openclaw", "qq"),
                "QQ",
                "QQ",
                "1",
                ConnectorSource.OPENCLAW,
                null,
                "chat",
                null,
                List.of(action),
                ConnectorTrustLevel.REVIEWED,
                "MIT",
                Map.of());
        ConnectorToolDefinition tool = new ConnectorToolDefinition(connector, action, gateway);

        Object result = tool.execute(
                Map.of("text", "hello"), new ToolExecutionContext("exec-1", "tenant-1", "user-1", null, Map.of()));

        assertThat(result).isEqualTo(Map.of("ok", true));
        assertThat(captured.get().context().tenantId()).isEqualTo("tenant-1");
        assertThat(captured.get().context().attributes()).containsEntry("tool", tool.name());
    }
}
