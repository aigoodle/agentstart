package io.aigoodle.workflow.node.builtin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.*;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.chat.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class NativeLlmNodeHttpTest {
    @Test
    void blockingAndStreamingUseNativeSdkAndRetainUsageFromTerminalFrames() throws Exception {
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
            var node = NodeDef.of("llm", NodeType.LLM).with("modelId", "m").with("prompt", "hello");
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
            verify(models, never()).getChatClient(anyString(), anyString());
            verify(models, times(1)).getChatModel(anyString(), anyString());
        } finally {
            server.stop(0);
        }
    }
}
