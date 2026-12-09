package io.aigoodle.runtime.agentscope;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.model.transport.HttpRequest;
import io.agentscope.core.model.transport.HttpResponse;
import io.agentscope.core.model.transport.HttpTransport;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.options.ModelOptions;
import io.aigoodle.model.provider.ModelEndpoint;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class AgentScopeModelsTest {
    @Test
    void qwenThinkingIsDisabledInFinalHttpJsonBeforeAndAfterToolsWithoutMutatingCachedProviderDefaults() {
        var transport = new CapturingTransport();
        var endpoint = ModelEndpoint.builder()
                .id("qwen-cached")
                .providerName("qwen")
                .modelName("qwen3.7-plus")
                .modelType(ModelType.LLM)
                .apiKey("offline-key")
                .baseUrl("https://offline.invalid/v1")
                .properties(Map.of("enable_thinking", true, "temperature", 0.6))
                .build();
        // Use the real SDK formatter, serializer and client; only the transport is in memory.
        var providerModel = OpenAIChatModel.builder()
                .modelName(endpoint.getModelName())
                .apiKey(endpoint.getApiKey())
                .baseUrl(endpoint.getBaseUrl())
                .stream(true)
                .generateOptions(AgentScopeModelAdapter.toSdk(
                        ModelOptions.build(endpoint.getProviderName(), endpoint.getProperties())))
                .httpTransport(transport)
                .build();
        try (var cached = NativeTestModels.instance(endpoint.getId(), endpoint, providerModel)) {
            var models = new AgentScopeModels();
            var agentModel = models.create(cached, Map.of("enable_thinking", false));
            var user = Msg.builder()
                    .name("user")
                    .role(MsgRole.USER)
                    .textContent("Generate a cat image")
                    .build();
            var tools = List.of(ToolSchema.builder()
                    .name("generate_image")
                    .description("Generate an image")
                    .parameters(Map.of("type", "object", "properties", Map.of("prompt", Map.of("type", "string"))))
                    .build());
            var first =
                    agentModel.stream(List.of(user), tools, null).collectList().block(Duration.ofSeconds(5));
            assertNotNull(first);
            var toolCall = first.stream()
                    .flatMap(response -> response.getContent().stream())
                    .filter(ToolUseBlock.class::isInstance)
                    .map(ToolUseBlock.class::cast)
                    .findFirst()
                    .orElseThrow();
            var assistant = Msg.builder()
                    .name("assistant")
                    .role(MsgRole.ASSISTANT)
                    .content(toolCall)
                    .build();
            var toolResult = Msg.builder()
                    .name("generate_image")
                    .role(MsgRole.TOOL)
                    .content(new ToolResultBlock(
                            toolCall.getId(), toolCall.getName(), NativeTestModels.text("Image ready")))
                    .build();
            var afterTool = agentModel.stream(List.of(user, assistant, toolResult), tools, null)
                    .blockLast(Duration.ofSeconds(5));
            assertNotNull(afterTool);
            assertEquals("Image ready", ((TextBlock) afterTool.getContent().getFirst()).getText());

            // A different invocation shares the provider handle and retains its original defaults.
            models.create(cached, Map.of()).stream(List.of(user), tools, null).blockLast(Duration.ofSeconds(5));
            assertEquals(3, transport.requests.size());
            var requests = transport.requests.stream()
                    .map(request -> JsonUtils.parseMap(request.getBody()))
                    .toList();
            assertEquals(false, requests.get(0).get("enable_thinking"));
            assertEquals(false, requests.get(1).get("enable_thinking"));
            assertEquals(true, requests.get(2).get("enable_thinking"));
            assertEquals(true, endpoint.getProperties().get("enable_thinking"));
            for (var request : requests) {
                assertEquals("qwen3.7-plus", request.get("model"));
                assertEquals(0.6, ((Number) request.get("temperature")).doubleValue());
            }
            @SuppressWarnings("unchecked")
            var messages = (List<Map<String, Object>>) requests.get(1).get("messages");
            assertTrue(messages.stream()
                    .anyMatch(message -> "tool".equals(message.get("role"))
                            && toolCall.getId().equals(message.get("tool_call_id"))));
            assertTrue(transport.requests.stream()
                    .allMatch(request -> "https://offline.invalid/v1/chat/completions".equals(request.getUrl())));
        }
    }

    private static final class CapturingTransport implements HttpTransport {
        private final List<HttpRequest> requests = new CopyOnWriteArrayList<>();

        @Override
        public HttpResponse execute(HttpRequest request) {
            throw new AssertionError("Only in-memory streaming responses are expected");
        }

        @Override
        public Flux<String> stream(HttpRequest request) {
            requests.add(request);
            String response = requests.size() == 1
                    ? """
                      {"id":"offline-1","object":"chat.completion.chunk","model":"qwen3.7-plus","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call-image","type":"function","function":{"name":"generate_image","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}
                      """
                    : """
                      {"id":"offline-next","object":"chat.completion.chunk","model":"qwen3.7-plus","choices":[{"index":0,"delta":{"role":"assistant","content":"Image ready"},"finish_reason":"stop"}]}
                      """;
            return Flux.just(response, "[DONE]");
        }

        @Override
        public void close() {}
    }
}
