package io.aigoodle.model.adapter.agentscope;

import io.agentscope.core.model.CachePolicy;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelCreationContext;
import io.agentscope.core.model.ModelRegistry;
import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.model.options.ModelOptions;
import io.aigoodle.model.provider.ModelBackend;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.provider.PredefinedModel;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** 使用 AgentScope 扩展注册表构建模型。供应商保留凭证、端点路由和能力声明的控制权。 */
public final class AgentScopeProviderModels implements ModelBackend {
    private static final String DASHSCOPE_URL = "https://dashscope.aliyuncs.com";
    private static final String QWEN_COMPATIBLE_URL = DASHSCOPE_URL + "/compatible-mode/v1";

    /** 根据平台目录选择 SDK 注册的供应商，凭证只来自当前租户端点。 */
    @Override
    public ChatModel chat(ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName) {
        String vendor = provider.getName();
        String path = endpoint.property("chatCompletionsPath");
        String base = endpoint.resolveBaseUrl(defaultUrl);
        String protocol = provider.chatProtocol();
        if (protocol == null) {
            protocol = switch (vendor) {
                case "moonshot", "kimi" -> "kimi";
                case "zhipu", "glm" -> "glm";
                case "deepseek", "ollama", "minimax" -> vendor;
                case "qwen" -> qwenProtocol(endpoint, path, base);
                default -> "openai";
            };
        }
        if (modelName == null || modelName.isBlank()) throw new IllegalArgumentException("Model name is required");
        if ("dashscope".equals(protocol)) {
            if (QWEN_COMPATIBLE_URL.equals(base)) base = DASHSCOPE_URL;
            if (base != null) base = base.replaceAll("/+$", "");
        }
        if ("openai".equals(vendor) && "https://api.openai.com".equals(base)) base += "/v1";
        if (base == null || base.isBlank()) throw new IllegalArgumentException("Base URL is required for " + vendor);
        String key = sdkApiKey(endpoint);
        if (!"ollama".equals(protocol) && (key == null || key.isBlank()))
            throw new IllegalArgumentException("API key is required for " + vendor);

        GenerateOptions defaults = providerOptions(vendor, endpoint);
        var context = ModelCreationContext.builder()
                .cachePolicy(CachePolicy.DISABLED) // 统一由平台实例工厂管理租户隔离和缓存失效。
                .baseUrl(base)
                .apiKey(key)
                .endpointPath(path)
                .stream(true)
                .component(GenerateOptions.class, defaults);
        String thinking = ModelOptions.resolveThinkingMode(endpoint.getProperties());
        if (thinking != null) context.enableThinking("enabled".equals(thinking));
        String id = protocol + ":" + modelName;
        if ("dashscope".equals(protocol)) return dashScope(id, context.build(), endpoint);
        Model model = ModelRegistry.resolve(id, context.build());
        // Ollama's provider only consumes OllamaOptions, not GenerateOptions.
        return AgentScopeModelAdapter.chat("ollama".equals(protocol) ? withOptions(model, defaults) : model);
    }

    // DashScope fixes thinking and tool-choice capabilities at construction. Keep the two
    // explicit modes local to this one endpoint and reuse them across concurrent invocations.
    private static ChatModel dashScope(String id, ModelCreationContext context, ModelEndpoint endpoint) {
        var defaults = context.component(GenerateOptions.class);
        if (context.getEnableThinking() == null && defaults.getThinkingBudget() != null)
            context = context.toBuilder().enableThinking(true).build();
        var base = context;
        var primary = ModelRegistry.resolve(id, base);
        var modes = new ConcurrentHashMap<Boolean, Model>();
        var disabled = defaults.getThinkingBudget() == null
                ? defaults
                : providerOptions(ModelOptions.build("qwen", endpoint.getProperties()).toBuilder()
                        .thinkingBudget(null)
                        .build());
        return AgentScopeModelAdapter.chat(primary, options -> {
            if (options == null) return primary;
            Object toggle = options.getAdditionalBodyParams().get("enable_thinking");
            Boolean enabled = toggle instanceof Boolean flag ? flag : null;
            if (enabled == null && options.getThinkingBudget() != null) enabled = true;
            if (enabled == null || enabled.equals(base.getEnableThinking())) return primary;
            return modes.computeIfAbsent(
                    enabled,
                    mode -> ModelRegistry.resolve(
                            id,
                            base.toBuilder()
                                    .enableThinking(mode)
                                    .component(GenerateOptions.class, mode ? defaults : disabled)
                                    .build()));
        });
    }

    private static String qwenProtocol(ModelEndpoint endpoint, String path, String base) {
        String protocol = endpoint.property("chatProtocol");
        if (protocol != null && !protocol.isBlank()) {
            if ("openai".equals(protocol)) return protocol;
            if (!"dashscope".equals(protocol) || (path != null && !path.isBlank()))
                throw new IllegalArgumentException("Invalid Qwen chatProtocol or conflicting chatCompletionsPath");
            return protocol;
        }
        // 已配置网关或自定义路径的旧端点沿用原协议，避免升级后请求被发往其他地址。
        if (path != null && !path.isBlank()) return "openai";
        if (QWEN_COMPATIBLE_URL.equals(base) && endpoint.resolveBaseUrl(null) == null) return "dashscope";
        if (base != null && DASHSCOPE_URL.equals(base.replaceAll("/+$", ""))) return "dashscope";
        return "openai";
    }

    @Override
    public io.aigoodle.ai.embedding.EmbeddingModel embedding(
            ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName) {
        return AgentScopeModelAdapter.embedding(embeddingSdk(provider, endpoint, defaultUrl, modelName));
    }

    /** 原生 Agent 可复用 SDK 模型。单次运行参数仅覆盖本次请求，不能改写共享实例。 */
    public static Model forAgent(ChatModel model, String provider, Map<String, Object> settings) {
        if (settings == null || settings.isEmpty()) return AgentScopeModelAdapter.toSdk(model);
        var options = AgentScopeModelAdapter.toSdk(ModelOptions.build(provider, settings));
        return withOptions(AgentScopeModelAdapter.toSdk(model, options), options);
    }

    private static GenerateOptions providerOptions(String provider, ModelEndpoint endpoint) {
        return providerOptions(ModelOptions.build(provider, endpoint.getProperties()));
    }

    private static GenerateOptions providerOptions(io.aigoodle.ai.chat.ChatOptions options) {
        var defaults = GenerateOptions.builder()
                .executionConfig(io.agentscope.core.model.ExecutionConfig.builder()
                        .timeout(java.time.Duration.ofSeconds(300))
                        .maxAttempts(3)
                        .build())
                .build();
        return GenerateOptions.mergeOptions(AgentScopeModelAdapter.toSdk(options), defaults);
    }

    // The SDK requires a non-empty key even for a local server with authentication disabled.
    private static String sdkApiKey(ModelEndpoint endpoint) {
        String key = endpoint.getApiKey();
        return "vllm".equals(endpoint.getProviderName()) && (key == null || key.isBlank()) ? "local" : key;
    }

    private static io.agentscope.core.embedding.EmbeddingModel embeddingSdk(
            ModelProvider provider, ModelEndpoint endpoint, String defaultUrl, String modelName) {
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
        if ("ollama".equals(provider.getName()))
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
