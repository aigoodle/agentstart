package io.aigoodle.workflow.node.builtin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.artifact.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.chat.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;

class LlmVisionInputsTest {
    private static final byte[] PNG = Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
    private static final String SELECTOR = "visionArtifactSelector";
    private final ModelService models = mock(ModelService.class);
    private final ArtifactService artifacts = mock(ArtifactService.class);
    private final LlmNodeExecutor executor = new LlmNodeExecutor(models, null, null, artifacts);
    private final NodeDef node = NodeDef.of("vision", NodeType.LLM)
            .with("modelId", "vl")
            .with("userPrompt", "描述上图")
            .with(SELECTOR, List.of("start", "visualIds"));
    private final ExecutionContext context = ExecutionContext.start(
            Map.of("_memory_owner_id", "other", "userId", "other", "tenantId", "other"), "conversation", null);

    @BeforeEach
    void setup() {
        context.setTenantId("caller");
        context.setUserId("owner");
        context.setResourceTenantId("publisher");
    }

    private Artifact image(String id, String mime, long size) {
        return new Artifact(
                id, null, null, null, null, "upload", "图片", "frame", "image", mime, size, "READY", 0, 0, null);
    }

    private void stored(String id, String mime, byte[] bytes) {
        when(artifacts.get("caller", "owner", id)).thenReturn(image(id, mime, bytes.length));
        when(artifacts.open("caller", "owner", id, 0, bytes.length))
                .thenAnswer(call -> new ByteArrayInputStream(bytes));
    }

    @Test
    void sendsOrderedImagesAndTextInActualOpenAiWireFormatWithoutPersistingBytes() throws Exception {
        var requests = new CopyOnWriteArrayList<Map<String, Object>>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compatible-mode/v1/chat/completions", exchange -> {
            requests.add(
                    JsonUtils.parseMap(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            var sse =
                    "data: {\"id\":\"response\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var body = exchange.getResponseBody()) {
                body.write(bytes);
            }
        });
        server.start();
        try {
            var model = BuiltinModelProviders.qwen()
                    .createChatModel(ModelEndpoint.builder()
                            .providerName("qwen")
                            .modelName("qwen3.7-plus")
                            .apiKey("mock")
                            .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/compatible-mode/v1")
                            .build());
            when(models.getModelClient("publisher", "vl")).thenReturn(ModelClient.create(model));
            when(models.getChatModel("publisher", "vl")).thenReturn(model);
            byte[] jpeg = HexFormat.of().parseHex("ffd8ffe000104a4649460001");
            stored("123", "image/png", PNG);
            stored("456", "image/jpeg", jpeg);
            context.getPool().put("start", "visualIds", "123, 456");
            var capture = new AtomicReference<Map<String, Object>>();
            try (var ignored = NodeInputCapture.open(capture::set)) {
                assertEquals("ok", executor.execute(node, context).getOutputs().get("text"));
            }
            context.setChatSink(new ChatStreamSink(ignored -> {}));
            var handle = (ChatFluxHandle)
                    executor.execute(node, context).getOutputs().get("text");
            assertEquals("ok", handle.getFutureMessage());
            assertEquals(2, requests.size());
            for (var body : requests) {
                var chat = (List<?>) body.get("messages");
                var parts = (List<?>) ((Map<?, ?>) chat.getLast()).get("content");
                assertEquals(3, parts.size());
                var first = (Map<?, ?>) parts.get(0);
                assertEquals("image_url", first.get("type"));
                assertEquals(
                        "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG),
                        ((Map<?, ?>) first.get("image_url")).get("url"));
                assertEquals(
                        "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg),
                        ((Map<?, ?>) ((Map<?, ?>) parts.get(1)).get("image_url")).get("url"));
                assertEquals("描述上图", ((Map<?, ?>) parts.getLast()).get("text"));
            }
            assertFalse(JsonUtils.toJson(capture.get()).contains("base64"));
            assertFalse(JsonUtils.toJson(context.getPool().snapshot()).contains("base64"));
            verify(artifacts, times(2)).get("caller", "owner", "123");
            verify(artifacts, never()).providerUrl(anyString(), anyString(), anyString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void serializedModelObservationsExcludeBinaryPayloadsAndHistoryIsUntouched() {
        stored("123", "image/png", PNG);
        var originals =
                List.of(ModelClient.message(MessageRole.USER, "历史"), ModelClient.message(MessageRole.USER, "本轮"));
        context.getPool().put("start", "visualIds", "123");
        var messages = LlmVisionInputs.attach(node.get(SELECTOR), context, originals, artifacts);
        assertSame(originals.getFirst(), messages.getFirst());
        assertEquals(1, originals.getLast().getContent().size());
        assertEquals(2, messages.getLast().getContent().size());
        assertEquals("本轮", messages.getLast().getTextContent());
        String encoded = Base64.getEncoder().encodeToString(PNG);
        assertFalse(JsonUtils.toJson(Map.of("messages", messages)).contains(encoded));
        assertFalse(messages.toString().contains(encoded));
        assertFalse(JsonUtils.mapper()
                .convertValue(Map.of("messages", messages), Map.class)
                .toString()
                .contains(encoded));
    }

    @Test
    void disabledAndEmptySelectionRemainTextOnly() {
        var message = List.of(ModelClient.message(MessageRole.USER, "prompt"));
        assertSame(message, LlmVisionInputs.attach(node.get(SELECTOR), context, message, null));
        context.getPool().put("start", "visualIds", "  ");
        assertSame(message, LlmVisionInputs.attach(node.get(SELECTOR), context, message, null));
        context.getPool().put("start", "visualIds", "123");
        node.getData().remove(SELECTOR);
        var chat = mock(ChatModel.class);
        when(chat.stream(any(), any(), any()))
                .thenReturn(reactor.core.publisher.Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("ok").build()))
                        .build()));
        when(models.getModelClient("publisher", "vl")).thenReturn(ModelClient.create(chat));
        assertEquals("ok", executor.execute(node, context).getOutputs().get("text"));
        verifyNoInteractions(artifacts);
    }

    @Test
    void preventsForeignOversizedOrInvalidImagesAndNeverCallsModel() {
        when(artifacts.get("caller", "owner", "123")).thenThrow(new IllegalStateException("secret-url"));
        when(artifacts.get("caller", "owner", "456")).thenReturn(image("456", "image/png", 5 * 1024 * 1024 + 1));
        stored("789", "image/png", new byte[22]);
        stored("111", "image/svg+xml", new byte[12]);
        for (Object value : List.of(
                "123", "456", "789", "111", "https://example.org/private", "1,2,3,4,5,6,7", "123,", List.of("1"))) {
            context.getPool().put("start", "visualIds", value);
            var result = executor.execute(node, context);
            assertEquals("vision_input_invalid", result.getErrorCode());
            assertEquals(Boolean.FALSE, result.getRetryable());
            assertFalse(result.getError().contains("secret-url"));
        }
        verifyNoInteractions(models);
    }
}
