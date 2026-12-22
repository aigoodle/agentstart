package io.aigoodle.model.adapter.agentscope;

import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.ollama.OllamaChatModel;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.agentscope.extensions.model.openai.compat.deepseek.DeepSeekFormatter;
import io.aigoodle.model.options.ModelOptions;
import io.aigoodle.model.provider.*;
import java.util.Map;
import java.util.Objects;

/** Shared AgentScope transports; providers retain authority over credentials, routing and capabilities. */
public final class AgentScopeProviderModels {
    private AgentScopeProviderModels() {}

    public static io.aigoodle.ai.chat.ChatModel openAi(
            ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName) {
        return AgentScopeModelAdapter.chat(openAiSdk(provider, endpoint, defaultUrl, modelName));
    }

    public static io.aigoodle.ai.chat.ChatModel ollama(ModelEndpoint endpoint, String defaultUrl) {
        return AgentScopeModelAdapter.chat(ollamaSdk(endpoint, defaultUrl));
    }

    public static io.aigoodle.ai.embedding.EmbeddingModel embedding(
            ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName, boolean ollama) {
        return AgentScopeModelAdapter.embedding(embeddingSdk(provider, endpoint, defaultUrl, modelName, ollama));
    }

    public static io.aigoodle.ai.chat.ChatModel withOptions(
            io.aigoodle.ai.chat.ChatModel model, String provider, Map<String, Object> settings) {
        if (settings == null || settings.isEmpty()) return model;
        return AgentScopeModelAdapter.chat(withSdkOptions(AgentScopeModelAdapter.toSdk(model), provider, settings));
    }

    private static GenerateOptions providerOptions(String provider, ModelEndpoint endpoint) {
        var defaults = GenerateOptions.builder()
                .executionConfig(io.agentscope.core.model.ExecutionConfig.builder()
                        .timeout(java.time.Duration.ofSeconds(300))
                        .maxAttempts(3)
                        .build())
                .build();
        return GenerateOptions.mergeOptions(
                AgentScopeModelAdapter.toSdk(ModelOptions.build(provider, endpoint.getProperties())), defaults);
    }

    // The SDK requires a non-empty key even for a local server with authentication disabled.
    private static String sdkApiKey(ModelEndpoint endpoint) {
        String key = endpoint.getApiKey();
        return "vllm".equals(endpoint.getProviderName()) && (key == null || key.isBlank()) ? "local" : key;
    }

    private static Model openAiSdk(
            ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName) {
        var builder = OpenAIChatModel.builder().modelName(modelName).apiKey(sdkApiKey(endpoint)).stream(true)
                .generateOptions(providerOptions(provider.getName(), endpoint));
        String base = endpoint.resolveBaseUrl(defaultUrl);
        if (base != null && !base.isBlank()) builder.baseUrl(base);
        if ("deepseek".equalsIgnoreCase(provider.getName())) builder.formatter(new DeepSeekFormatter());
        String path = endpoint.property("chatCompletionsPath");
        if (path != null && !path.isBlank()) builder.endpointPath(path);
        return builder.build();
    }

    private static Model ollamaSdk(ModelEndpoint endpoint, String defaultUrl) {
        Model model =
                OllamaChatModel.builder()
                        .modelName(endpoint.getModelName())
                        .baseUrl(endpoint.resolveBaseUrl(defaultUrl))
                        .stream(true)
                        .build();
        return withOptions(model, providerOptions("ollama", endpoint));
    }

    private static io.agentscope.core.embedding.EmbeddingModel embeddingSdk(
            ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName, boolean ollama) {
        Integer dimensions = endpoint.intProperty("dimensions");
        if (dimensions == null)
            dimensions = provider.predefinedModels().stream()
                    .filter(m -> endpoint.getModelName().equals(m.getModel()))
                    .map(PredefinedModel::getDimensions)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
        if (dimensions == null || dimensions <= 0)
            throw new IllegalArgumentException("Configure embedding dimensions for " + endpoint.getModelName());
        String base = endpoint.resolveBaseUrl(defaultUrl);
        if (ollama)
            return io.agentscope.core.embedding.ollama.OllamaTextEmbedding.builder()
                    .modelName(modelName)
                    .baseUrl(base)
                    .dimensions(dimensions)
                    .executionConfig(
                            providerOptions(provider.getName(), endpoint).getExecutionConfig())
                    .build();
        // Embeddings use the vendor base directly; the OpenAI SDK appends /embeddings.
        if (base != null && base.matches("https?://[^/]+/?")) base = base.replaceAll("/$", "") + "/v1";
        return io.agentscope.core.embedding.openai.OpenAITextEmbedding.builder()
                .modelName(modelName)
                .apiKey(sdkApiKey(endpoint))
                .baseUrl(base)
                .dimensions(dimensions)
                .executionConfig(providerOptions(provider.getName(), endpoint).getExecutionConfig())
                .build();
    }

    private static Model withSdkOptions(Model model, String provider, Map<String, Object> settings) {
        if (settings == null || settings.isEmpty()) return model;
        return withOptions(model, AgentScopeModelAdapter.toSdk(ModelOptions.build(provider, settings)));
    }

    private static Model withOptions(Model delegate, GenerateOptions defaults) {
        return new Model() {
            public String getModelName() {
                return delegate.getModelName();
            }

            public int getContextWindowSize() {
                return delegate.getContextWindowSize();
            }

            public boolean observesProviderAttempts() {
                return delegate.observesProviderAttempts();
            }

            public boolean supportsNativeStructuredOutput() {
                return delegate.supportsNativeStructuredOutput();
            }

            public boolean supportsNativeStructuredOutputWithTools() {
                return delegate.supportsNativeStructuredOutputWithTools();
            }

            public boolean supportsToolChoiceSpecific() {
                return delegate.supportsToolChoiceSpecific();
            }

            public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse> stream(
                    java.util.List<io.agentscope.core.message.Msg> messages,
                    java.util.List<io.agentscope.core.model.ToolSchema> tools,
                    GenerateOptions options) {
                return delegate.stream(messages, tools, GenerateOptions.mergeOptions(options, defaults));
            }
        };
    }
}
