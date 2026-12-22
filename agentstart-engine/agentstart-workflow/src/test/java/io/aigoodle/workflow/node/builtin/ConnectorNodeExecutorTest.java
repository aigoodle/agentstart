package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import io.aigoodle.channel.ChannelConnectionService;
import io.aigoodle.channel.ChannelRuntimeProvider;
import io.aigoodle.channel.ChannelRuntimeRegistry;
import io.aigoodle.channel.ChannelSendResult;
import io.aigoodle.connector.execution.ConnectorResult;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConnectorNodeExecutorTest {
    @Test
    void genericPluginPanelTimeoutAlsoExtendsTheDefaultWorkflowBudget() {
        var node = NodeDef.of("plugin", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "example")
                .with("actionId", "run")
                .with("timeoutMillis", 600000);
        var graph = new io.aigoodle.workflow.graph.WorkflowGraph();
        graph.addNode(node);
        var executor = new ConnectorNodeExecutor(request -> ConnectorResult.success(Map.of()));
        assertThat(executor.attemptTimeout(node, java.time.Duration.ofMinutes(1)))
                .isEqualTo(java.time.Duration.ofSeconds(600));
        assertThat(io.aigoodle.workflow.engine.WorkflowRunOptions.defaults(graph)
                        .workflowTimeout())
                .isEqualTo(java.time.Duration.ofSeconds(720));
    }

    @Test
    void selectedImageTimeoutExtendsLegacyNodeAndDefaultWorkflowDeadlines() {
        var node = NodeDef.of("image", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate")
                .with("timeoutMillis", 180000)
                .with("inputs", Map.of("prompt", "cat", "timeoutSeconds", 600));
        var executor = new ConnectorNodeExecutor(request -> ConnectorResult.success(Map.of()));
        assertThat(executor.attemptTimeout(node, java.time.Duration.ofMinutes(1)))
                .isEqualTo(java.time.Duration.ofSeconds(630));
        var graph = new io.aigoodle.workflow.graph.WorkflowGraph();
        graph.addNode(node);
        assertThat(io.aigoodle.workflow.engine.WorkflowRunOptions.defaults(graph)
                        .workflowTimeout())
                .isEqualTo(java.time.Duration.ofSeconds(750));
        node.with("inputs", Map.of("prompt", "cat"));
        assertThat(executor.attemptTimeout(node, java.time.Duration.ofMinutes(1)))
                .isEqualTo(java.time.Duration.ofSeconds(180));
        assertThat(io.aigoodle.workflow.engine.WorkflowRunOptions.defaults(graph)
                        .workflowTimeout())
                .isEqualTo(java.time.Duration.ofMinutes(5));
    }

    @Test
    void imageConnectorUsesConfiguredConversationImageAsStructuredReference() {
        var memory = mock(io.aigoodle.memory.MemoryManager.class);
        var history = new io.aigoodle.memory.MemoryItem(
                "m",
                "tenant-a",
                "owner-a",
                "conv-a",
                io.aigoodle.memory.MemoryTier.CONVERSATION,
                io.aigoodle.memory.MemoryRole.ASSISTANT,
                "{\"text\":\"done\",\"files\":[{\"artifactId\":\"123\",\"kind\":\"image\",\"url\":\"/files/123\"}]}",
                .5,
                java.time.Instant.now(),
                null,
                0,
                Map.of());
        when(memory.history("tenant-a", "owner-a", "conv-a", 100)).thenReturn(java.util.List.of(history));
        var requests = new java.util.ArrayList<io.aigoodle.connector.execution.ConnectorExecutionRequest>();
        var executor = new ConnectorNodeExecutor(
                request -> {
                    requests.add(request);
                    assertThat(request.arguments().get("prompt")).isEqualTo("换成海边");
                    return ConnectorResult.success(Map.of());
                },
                null,
                null,
                null,
                memory);
        var context = ExecutionContext.start(
                Map.of("_memory_tenant_id", "tenant-a", "_memory_owner_id", "owner-a"), "conv-a", null);
        var node = NodeDef.of("image", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate")
                .with(
                        "inputs",
                        Map.of(
                                "mode",
                                "IMAGE_TO_IMAGE",
                                "prompt",
                                "换成海边",
                                "referenceImages",
                                "{{#sys.history_generated_image#}}"));
        assertThat(executor.execute(node, context).isFailed()).isFalse();
        assertThat(requests.getFirst().arguments())
                .containsEntry("referenceImages", java.util.List.of(Map.of("artifactId", "123", "kind", "image")))
                .containsEntry("mode", "IMAGE_TO_IMAGE");
        verify(memory).history("tenant-a", "owner-a", "conv-a", 100);
        when(memory.history("tenant-a", "owner-a", "conv-a", 100)).thenReturn(java.util.List.of());
        assertThat(executor.execute(node, context).isFailed()).isFalse();
        assertThat(requests.getLast().arguments())
                .containsEntry("mode", "TEXT_TO_IMAGE")
                .doesNotContainKey("referenceImages");
    }

    @Test
    void pluginInputsPreserveFileArraysAndNumbersWhilePromptsRenderAsText() {
        var files = java.util.List.of(Map.of("url", "https://files.example/cat.png"));
        var context = ExecutionContext.start(Map.of(), "conversation", null);
        context.setTenantId("tenant-a");
        context.setAppId("catalog-app-id");
        context.getPool().put("start", "files", files);
        context.getPool().put("start", "seed", 42);
        context.getPool().put("start", "subject", "cat");
        var executor = new ConnectorNodeExecutor(request -> {
            assertThat(request.arguments().get("referenceImages")).isEqualTo(files);
            assertThat(request.arguments().get("seed")).isEqualTo(42);
            assertThat(request.arguments().get("prompt")).isEqualTo("Draw a cat");
            assertThat(request.context().tenantId()).isEqualTo("tenant-a");
            assertThat(request.context().attributes()).containsEntry("appId", "catalog-app-id");
            return ConnectorResult.success(Map.of("imageUrl", "https://images.example/result.png"));
        });
        var node = NodeDef.of("image", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate")
                .with(
                        "inputs",
                        Map.of(
                                "referenceImages",
                                "{{#start.files#}}",
                                "seed",
                                "{{#start.seed#}}",
                                "prompt",
                                "Draw a {{#start.subject#}}"));
        assertThat(executor.execute(node, context).isFailed()).isFalse();
    }

    @Test
    void designerEmptyCompatibilityInputIsNotSentToStrictPluginSchema() {
        var context = ExecutionContext.start(Map.of(), "conversation", null);
        var inputs = Map.<String, Object>of("prompt", "draw a cat", "mode", "TEXT_TO_IMAGE", "watermark", true);
        var executor = new ConnectorNodeExecutor(request -> {
            assertThat(request.arguments())
                    .containsExactlyInAnyOrderEntriesOf(inputs)
                    .doesNotContainKey("input");
            return ConnectorResult.success(Map.of());
        });
        for (String blank : java.util.List.of("", " ", "\n")) {
            var node = NodeDef.of("CONNECTOR_811575l5v", NodeType.CONNECTOR)
                    .with("provider", "plugin")
                    .with("connectorId", "media.image")
                    .with("actionId", "generate")
                    .with("inputs", inputs)
                    .with("inputField", "input")
                    .with("inputText", blank);
            var captured = new java.util.concurrent.atomic.AtomicReference<Map<String, Object>>();
            try (var capture = io.aigoodle.workflow.node.NodeInputCapture.open(captured::set)) {
                assertThat(executor.execute(node, context).isFailed()).isFalse();
            }
            assertThat(captured.get().get("inputs")).isEqualTo(inputs);
        }
    }

    @Test
    void switchingToPluginDefaultsDoesNotRetainAPreviouslySelectedConnection() {
        var executor = new ConnectorNodeExecutor(request -> {
            assertThat(request.connectionId()).isNull();
            return ConnectorResult.success(Map.of());
        });
        var node = NodeDef.of("image", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate")
                .with("connectionSource", "DEFAULT")
                .with("connectionId", "old-selection");
        assertThat(executor.execute(node, ExecutionContext.start(Map.of(), "conversation", null))
                        .isFailed())
                .isFalse();
    }

    @Test
    void persistedDesignerBlankIdsAreOmittedAtTheExecutionBoundary() {
        var context = ExecutionContext.start(Map.of(), "conversation", null);
        context.setTenantId("tenant-a");
        var executor = new ConnectorNodeExecutor(request -> {
            assertThat(request.installationId()).isNull();
            assertThat(request.connectionId()).isNull();
            assertThat(request.context().tenantId()).isEqualTo("tenant-a");
            return ConnectorResult.success(Map.of());
        });
        var node = NodeDef.of("CONNECTOR_811575l5v", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate")
                .with("installationId", "")
                .with("connectionId", "");
        assertThat(executor.execute(node, context).isFailed()).isFalse();
    }

    @Test
    void nonIdempotentPluginUsesRegisteredContractForRetryAndRecovery() {
        var registry = mock(io.aigoodle.connector.registry.ConnectorRegistry.class);
        var definition = mock(io.aigoodle.connector.ConnectorDefinition.class);
        var action = new io.aigoodle.connector.ConnectorActionDefinition(
                "generate", "Generate", null, null, null, false, java.time.Duration.ofSeconds(180), null, Map.of());
        when(registry.get(any())).thenReturn(definition);
        when(definition.action("generate")).thenReturn(action);
        var executor = new ConnectorNodeExecutor(request -> null, null, null, registry);
        var node = NodeDef.of("image", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate");
        assertThat(executor.executionMode(node)).isEqualTo(io.aigoodle.workflow.node.NodeExecutionMode.SIDE_EFFECT);
        assertThat(executor.resumable(node)).isFalse();
        node.with("idempotencyKey", "an-arbitrary-client-key");
        assertThat(executor.resumable(node)).isFalse();
    }

    @Test
    void dispatchesProviderNeutralConnectorWithResolvedVariables() {
        ConnectorNodeExecutor executor = new ConnectorNodeExecutor(request -> {
            assertThat(request.connector().externalForm()).isEqualTo("openclaw:qq-bot");
            assertThat(request.arguments()).containsEntry("message", "hello Ada");
            return ConnectorResult.success(Map.of("messageId", "m-1"));
        });
        ExecutionContext context = ExecutionContext.start(Map.of("name", "Ada"), "c-1", null);
        context.setTenantId("acme");
        NodeDef node = NodeDef.of("send", NodeType.CONNECTOR)
                .with("provider", "openclaw")
                .with("connectorId", "qq-bot")
                .with("actionId", "send_message")
                .with("inputs", Map.of("message", "hello {{#sys.name#}}"));

        assertThat(executor.execute(node, context).getOutputs().get("result"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("success", true)
                .containsEntry("provider", "openclaw")
                .containsEntry("data", Map.of("messageId", "m-1"));
    }

    @Test
    void mapsGenericTextInputAndResolvesNestedVariables() {
        ConnectorNodeExecutor executor = new ConnectorNodeExecutor(request -> {
            assertThat(request.arguments()).containsEntry("query", "summarize Ada");
            assertThat(request.arguments().get("options"))
                    .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                    .containsEntry("owner", "Ada");
            return ConnectorResult.success("ok");
        });
        ExecutionContext context = ExecutionContext.start(Map.of("name", "Ada"), "c-1", null);
        NodeDef node = NodeDef.of("call", NodeType.CONNECTOR)
                .with("provider", "openclaw")
                .with("connectorId", "tool")
                .with("actionId", "run")
                .with("inputField", "query")
                .with("inputText", "summarize {{#sys.name#}}")
                .with("inputs", Map.of("options", Map.of("owner", "{{#sys.name#}}")));
        assertThat(executor.execute(node, context).isFailed()).isFalse();
    }

    @Test
    void sendsThroughTheSameAccountAndSenderSelectedByStartTrigger() {
        ChannelConnectionService connections = mock(ChannelConnectionService.class);
        ChannelRuntimeProvider runtime = mock(ChannelRuntimeProvider.class);
        when(runtime.type()).thenReturn("openclaw");
        when(runtime.nodeId()).thenReturn("openclaw-default");
        when(runtime.sendWithResult(any())).thenReturn(new ChannelSendResult("qq-message-2", Map.of()));
        when(connections.get("connection-1", "tenant-1"))
                .thenReturn(new ChannelConnectionService.View(
                        "connection-1",
                        "tenant-1",
                        "USER",
                        "owner-1",
                        "openclaw",
                        "qqbot",
                        "招生机器人",
                        "ACTIVE",
                        "ONLINE",
                        "runtime-account-1",
                        null,
                        null,
                        "openclaw-default",
                        Map.of(),
                        true,
                        null,
                        null,
                        1L));
        ConnectorNodeExecutor executor = new ConnectorNodeExecutor(
                request -> null, connections, new ChannelRuntimeRegistry(java.util.List.of(runtime)));
        ExecutionContext context = ExecutionContext.start(Map.of(), "conversation-1", null);
        context.setTenantId("tenant-1");
        context.setUserId("owner-1");
        context.getPool()
                .putAll(
                        "start",
                        Map.of(
                                "triggers", Map.of("type", "connector", "connectionId", "connection-1"),
                                "message",
                                        Map.of(
                                                "senderId",
                                                "qq-user-1",
                                                "replyTargetId",
                                                "qq-user-1",
                                                "conversationId",
                                                "qq-conversation-1")));
        NodeDef node = NodeDef.of("reply", NodeType.CONNECTOR)
                .with("connectorMode", "CHANNEL_MESSAGE")
                .with("channelSource", "REPLY_TRIGGER")
                .with("messageType", "TEXT")
                .with("messageContent", "处理完成");

        assertThat(executor.execute(node, context).getOutputs().get("result"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("messageId", "qq-message-2")
                .containsEntry("targetId", "qq-user-1");
        var outbound = org.mockito.ArgumentCaptor.forClass(io.aigoodle.channel.ChannelOutboundMessage.class);
        verify(runtime).sendWithResult(outbound.capture());
        assertThat(outbound.getValue().accountId()).isEqualTo("runtime-account-1");
        assertThat(outbound.getValue().targetId()).isEqualTo("qq-user-1");
    }

    @Test
    void rejectsDynamicPersonalAccountOwnedByAnotherUser() {
        ChannelConnectionService connections = mock(ChannelConnectionService.class);
        when(connections.get("private-connection", "tenant-1"))
                .thenReturn(new ChannelConnectionService.View(
                        "private-connection",
                        "tenant-1",
                        "USER",
                        "other-user",
                        "openclaw",
                        "qqbot",
                        "私人机器人",
                        "ACTIVE",
                        "ONLINE",
                        "account-1",
                        null,
                        null,
                        "openclaw-default",
                        Map.of(),
                        true,
                        null,
                        null,
                        1L));
        ConnectorNodeExecutor executor = new ConnectorNodeExecutor(
                request -> null, connections, new ChannelRuntimeRegistry(java.util.List.of()));
        ExecutionContext context =
                ExecutionContext.start(Map.of("connection", "private-connection", "target", "u-1"), "c-1", null);
        context.setTenantId("tenant-1");
        context.setUserId("current-user");
        NodeDef node = NodeDef.of("send", NodeType.CONNECTOR)
                .with("connectorMode", "CHANNEL_MESSAGE")
                .with("channelSource", "DYNAMIC")
                .with("channelConnectionId", "{{#sys.connection#}}")
                .with("targetId", "{{#sys.target#}}")
                .with("messageContent", "hello");

        var result = executor.execute(node, context);
        assertThat(result.isFailed()).isTrue();
        assertThat(result.getError()).contains("cannot use");
    }

    @Test
    void emptyRenderedVideoPromptDoesNotReachPlugin() {
        var executor = new ConnectorNodeExecutor(request -> {
            throw new AssertionError("Empty prompt should never be submitted");
        });
        var node = NodeDef.of("video", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.video")
                .with("actionId", "generate")
                .with("inputs", Map.of("prompt", "{{#sys.query#}}"));
        var result = executor.execute(node, ExecutionContext.start(Map.of("query", "   "), "conv-video", null));
        assertThat(result.isFailed()).isTrue();
        assertThat(result.getError()).contains("inputs.prompt");
    }

    @Test
    void videoFirstFrameUsesCurrentUploadAndMissingImageDoesNotSubmit() {
        var requests = new java.util.ArrayList<io.aigoodle.connector.execution.ConnectorExecutionRequest>();
        var executor = new ConnectorNodeExecutor(request -> {
            requests.add(request);
            return ConnectorResult.success(Map.of());
        });
        var node = NodeDef.of("video", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.video")
                .with("actionId", "generate")
                .with("videoReferenceSource", "CURRENT_UPLOAD")
                .with("inputs", Map.of("prompt", "镜头推进", "parameters", Map.of("duration", 5)));
        var missing = executor.execute(node, ExecutionContext.start(Map.of(), "conv-video", null));
        assertThat(requests).isEmpty();
        assertThat(missing.getError()).contains("首帧图片");
        executor.execute(
                node,
                ExecutionContext.start(
                        Map.of("attachments", java.util.List.of(Map.of("artifactId", "123", "kind", "image"))),
                        "conv-video",
                        null));
        assertThat(requests).hasSize(1);
        assertThat(((Map<?, ?>) requests.getFirst().arguments().get("parameters")).containsKey("img_url"))
                .isTrue();
        assertThat(String.valueOf(requests.getFirst().arguments().get("parameters")))
                .contains("123");
    }
}
