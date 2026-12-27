package io.aigoodle.workflow.node.builtin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.AgentMessage;
import io.aigoodle.agent.api.ChatOverrides;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.*;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.chat.*;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NativeLlmNodeHttpTest {
    @ParameterizedTest
    @ValueSource(strings = {"max_tokens", "max_completion_tokens"})
    void blockingAndStreamingUseNativeSdkAndRetainUsageFromTerminalFrames(String limit) throws Exception {
        var requests = new CopyOnWriteArrayList<Map<String, Object>>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            requests.add(JsonUtils.parseMap(
                    new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)));
            String sse =
                    "data: {\"id\":\"native\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"hello\"},\"finish_reason\":null}]}\n\n"
                            + "data: {\"id\":\"native\",\"choices\":[],\"usage\":{\"prompt_tokens\":8,\"completion_tokens\":2,\"total_tokens\":10}}\n\ndata: [DONE]\n\n";
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            var bytes = sse.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            var model = BuiltinModelProviders.custom()
                    .createChatModel(ModelEndpoint.builder()
                            .providerName("openai-compatible")
                            .modelName("native-http")
                            .apiKey("offline")
                            .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                            .build());
            var models = mock(ModelService.class);
            when(models.getModelClient("default", "m")).thenReturn(ModelClient.create(model));
            when(models.getChatModel("default", "m")).thenReturn(model);
            var executor = new LlmNodeExecutor(models);
            var node = NodeDef.of("llm", NodeType.LLM).with("modelId", "m").with("prompt", "hello")
                    .with("systemPrompt", "app rule");
            node.setChatOverrides(new ChatOverrides(
                    List.of(AgentMessage.user("first"), AgentMessage.assistant("reply")),
                    0.15, 0.75, limit.equals("max_tokens") ? 42 : null, List.of("end"), 0.25, -0.5,
                    limit.equals("max_completion_tokens") ? 42 : null));
            var context = ExecutionContext.start(Map.of(), "c", null);
            context.setTenantId("default");
            var result = executor.execute(node, context);
            assertEquals("hello", result.getOutputs().get("text"));
            assertEquals(10L, result.getTokenCount());
            context.setChatSink(new ChatStreamSink(ignored -> {}));
            var streaming = executor.execute(node, context);
            var step = StepRecord.completed(node, streaming, 0);
            var handle = (ChatFluxHandle) streaming.getOutputs().get("text");
            assertEquals("hello", handle.getFutureMessage());
            assertEquals("hello", handle.getFutureMessage());
            assertEquals(10L, streaming.getTokenCount());
            assertEquals(10L, step.getTokenCount());
            assertEquals(2, requests.size(), "Re-reading the handle must not make another provider request");
            var usage = WorkflowRunResult.forRun("r", List.of(StepRecord.completed(node, result, 1), step))
                    .chatUsage();
            assertEquals(16L, usage.inputTokens());
            assertEquals(4L, usage.outputTokens());
            assertNull(WorkflowRunResult.forRun("r", List.of()).chatUsage());
            for (var request : requests) {
                assertEquals(0.15, request.get("temperature"));
                assertEquals(0.75, request.get("top_p"));
                assertEquals(42, request.get(limit));
                assertFalse(request.containsKey(limit.equals("max_tokens") ? "max_completion_tokens" : "max_tokens"));
                assertEquals(List.of("end"), request.get("stop"));
                assertEquals(0.25, request.get("presence_penalty"));
                assertEquals(-0.5, request.get("frequency_penalty"));
                var messages = JsonUtils.mapper().valueToTree(request.get("messages"));
                assertEquals(List.of("system", "user", "assistant", "user"), messages.findValuesAsText("role"));
                assertEquals(List.of("app rule", "first", "reply", "hello"), messages.findValuesAsText("content"));
            }
            verify(models, never()).getChatClient(anyString(), anyString());
            verify(models, times(1)).getChatModel(anyString(), anyString());
        } finally {
            server.stop(0);
        }
    }
}
