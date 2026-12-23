package io.aigoodle.model.adapter.agentscope;

import static org.assertj.core.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.model.ModelRegistry;
import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.options.ModelOptions;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.provider.builtin.OllamaModelProvider;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.runtime.ModelInstanceFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class AgentScopeProviderModelsTest {
    @Test
    void discoversAllPackagedExtensionsAndUsesVendorCapabilities() {
        for (String id : List.of("openai", "deepseek", "glm", "kimi", "minimax", "ollama", "dashscope"))
            assertThat(ModelRegistry.canResolve(id + ":example")).as(id).isTrue();

        assertThat(chat(BuiltinModelProviders.openai(), "gpt-4o").supportsToolChoiceSpecific())
                .isTrue();
        assertThat(chat(BuiltinModelProviders.deepseek(), "deepseek-chat").supportsNativeStructuredOutput())
                .isFalse();
        assertThat(chat(BuiltinModelProviders.zhipu(), "glm-4-plus").supportsNativeStructuredOutput())
                .isFalse();
        var kimi = chat(BuiltinModelProviders.moonshot(), "kimi-k2.5");
        assertThat(kimi.supportsNativeStructuredOutput()).isTrue();
        assertThat(kimi.supportsNativeStructuredOutputWithTools()).isFalse();
        assertThat(chat(new OllamaModelProvider(), "qwen3:8b").getModelName()).isEqualTo("qwen3:8b");
        var qwen = chat(BuiltinModelProviders.qwen(), "qwen-plus");
        assertThat(AgentScopeModelAdapter.toSdk(qwen).getClass().getName()).endsWith(".DashScopeChatModel");
        assertThat(AgentScopeProviderModels.forAgent(qwen, "qwen", Map.of()))
                .isSameAs(AgentScopeModelAdapter.toSdk(qwen));
    }

    private static ChatModel chat(ModelProvider provider, String name) {
        return provider.createChatModel(ModelEndpoint.builder()
                .providerName(provider.getName())
                .modelName(name)
                .apiKey("offline")
                .build());
    }

    @Test
    void onlyTheTenantCacheReusesModels() {
        var provider = BuiltinModelProviders.moonshot();
        try (var factory = new ModelInstanceFactory(new ModelProviderRegistry(List.of(provider)))) {
            var endpoint = ModelEndpoint.builder()
                    .providerName("moonshot")
                    .id("same-id")
                    .modelName("kimi-k2.5")
                    .modelType(ModelType.LLM)
                    .tenantId("a")
                    .apiKey("offline")
                    .build();
            var first = factory.getOrCreate(endpoint);
            var sdk = AgentScopeModelAdapter.toSdk(first.getAgentChatModel());
            assertThat(factory.getOrCreate(endpoint)).isSameAs(first);
            factory.evict("a", "same-id");
            assertThat(AgentScopeModelAdapter.toSdk(
                            factory.getOrCreate(endpoint).getAgentChatModel()))
                    .isNotSameAs(sdk);
            var other = ModelEndpoint.builder()
                    .providerName("moonshot")
                    .id("same-id")
                    .modelName("kimi-k2.5")
                    .modelType(ModelType.LLM)
                    .tenantId("b")
                    .apiKey("other")
                    .build();
            assertThat(factory.getOrCreate(other)).isNotSameAs(factory.getOrCreate(endpoint));
        }
    }

    @Test
    void nativeDashScopeAndExistingGatewaysKeepSeparateWireProtocols() throws Exception {
        var paths = new CopyOnWriteArrayList<String>();
        var auth = new CopyOnWriteArrayList<String>();
        var bodies = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            paths.add(path);
            auth.add(exchange.getRequestHeaders().getFirst("Authorization"));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String response = path.startsWith("/api/")
                    ? """
                    data: {"request_id":"test","output":{"choices":[{"message":{"role":"assistant","content":"pong"},"finish_reason":"stop"}]}}

                    """
                    : """
                    data: {"id":"test","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"pong"},"finish_reason":"stop"}]}

                    data: [DONE]

                    """;
            byte[] data = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, data.length);
            try (var out = exchange.getResponseBody()) {
                out.write(data);
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            var qwen = BuiltinModelProviders.qwen();
            var nativeChat = qwen.createChatModel(ModelEndpoint.builder()
                    .modelName("qwen-plus")
                    .providerName("qwen")
                    .baseUrl(base)
                    .apiKey("native")
                    .properties(Map.of("chatProtocol", "dashscope", "temperature", 0.4, "maxAttempts", 1))
                    .build());
            var options = ModelOptions.build("qwen", Map.of("thinkingMode", "enabled", "thinkingBudget", 512));
            assertThat(ModelClient.create(nativeChat)
                            .prompt()
                            .user("ping")
                            .options(options)
                            .call()
                            .content())
                    .isEqualTo("pong");
            var disabled = AgentScopeProviderModels.forAgent(nativeChat, "qwen", Map.of("enable_thinking", false));
            assertThat(ModelClient.create(AgentScopeModelAdapter.chat(disabled))
                            .prompt()
                            .user("ping")
                            .call()
                            .content())
                    .isEqualTo("pong");
            assertThat(ModelClient.create(nativeChat)
                            .prompt()
                            .user("ping")
                            .call()
                            .content())
                    .isEqualTo("pong");
            var gateway = qwen.createChatModel(ModelEndpoint.builder()
                    .modelName("qwen-plus")
                    .providerName("qwen")
                    .baseUrl(base + "/compatible-mode/v1")
                    .apiKey("gateway")
                    .build());
            assertThat(ModelClient.create(gateway).prompt().user("ping").call().content())
                    .isEqualTo("pong");
            var kimi = BuiltinModelProviders.moonshot()
                    .createChatModel(ModelEndpoint.builder()
                            .modelName("kimi-k2.5")
                            .providerName("moonshot")
                            .baseUrl(base)
                            .apiKey("kimi")
                            .properties(Map.of("chatCompletionsPath", "/custom/chat"))
                            .build());
            assertThat(ModelClient.create(kimi)
                            .prompt()
                            .user("ping")
                            .options(options)
                            .call()
                            .content())
                    .isEqualTo("pong");
            String path = "/api/v1/services/aigc/text-generation/generation";
            assertThat(paths).containsExactly(path, path, path, "/compatible-mode/v1/chat/completions", "/custom/chat");
            assertThat(auth)
                    .containsExactly(
                            "Bearer native", "Bearer native", "Bearer native", "Bearer gateway", "Bearer kimi");
            var parameters = JsonUtils.readTree(bodies.getFirst()).path("parameters");
            assertThat(parameters.path("enable_thinking").asBoolean()).isTrue();
            assertThat(parameters.path("thinking_budget").asInt()).isEqualTo(512);
            assertThat(parameters.path("temperature").asDouble()).isEqualTo(0.4);
            var off = JsonUtils.readTree(bodies.get(1)).path("parameters");
            assertThat(off.has("enable_thinking")).isTrue();
            assertThat(off.get("enable_thinking").asBoolean()).isFalse();
            assertThat(off.has("thinking_budget")).isFalse();
            var initial = JsonUtils.readTree(bodies.get(2)).path("parameters");
            assertThat(initial.has("enable_thinking")).isFalse();
            assertThat(initial.has("thinking_budget")).isFalse();
            assertThat(JsonUtils.readTree(bodies.get(3)).has("messages")).isTrue();
            assertThat(JsonUtils.readTree(bodies.get(4)).has("thinking_budget")).isFalse();
        } finally {
            server.stop(0);
        }
    }
}
