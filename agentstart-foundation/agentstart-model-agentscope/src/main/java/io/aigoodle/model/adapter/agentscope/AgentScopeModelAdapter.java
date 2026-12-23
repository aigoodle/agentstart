package io.aigoodle.model.adapter.agentscope;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.ai.embedding.*;
import io.aigoodle.common.util.JsonUtils;
import java.util.*;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 平台与 AgentScope 的双向转换边界。业务消息、工具参数和用量统一在此映射。 */
public final class AgentScopeModelAdapter {
    private AgentScopeModelAdapter() {}

    public static ChatModel chat(io.agentscope.core.model.Model model) {
        return new ChatAdapter(model, options -> model);
    }

    static ChatModel chat(
            io.agentscope.core.model.Model model,
            Function<io.agentscope.core.model.GenerateOptions, io.agentscope.core.model.Model> select) {
        return new ChatAdapter(model, select);
    }

    public static EmbeddingModel embedding(io.agentscope.core.embedding.EmbeddingModel model) {
        return new EmbeddingAdapter(model);
    }

    private record ChatAdapter(
            io.agentscope.core.model.Model sdk,
            Function<io.agentscope.core.model.GenerateOptions, io.agentscope.core.model.Model> select)
            implements ChatModel, AutoCloseable {
        public String getModelName() {
            return sdk.getModelName();
        }

        public int getContextWindowSize() {
            return sdk.getContextWindowSize();
        }

        public boolean observesProviderAttempts() {
            return sdk.observesProviderAttempts();
        }

        public boolean supportsNativeStructuredOutput() {
            return sdk.supportsNativeStructuredOutput();
        }

        public boolean supportsNativeStructuredOutputWithTools() {
            return sdk.supportsNativeStructuredOutputWithTools();
        }

        public boolean supportsToolChoiceSpecific() {
            return sdk.supportsToolChoiceSpecific();
        }

        public Flux<ChatResponse> stream(List<ChatMessage> messages, List<ToolSchema> tools, ChatOptions options) {
            return Flux.deferContextual(context -> {
                var requestOptions = toSdk(options);
                var source = select.apply(requestOptions).stream(
                        messages.stream().map(AgentScopeModelAdapter::toSdk).toList(),
                        tools == null
                                ? List.of()
                                : tools.stream()
                                        .map(AgentScopeModelAdapter::toSdk)
                                        .toList(),
                        requestOptions);
                if (context.hasKey(ModelAttemptObserver.class)) {
                    ModelAttemptObserver observer = context.get(ModelAttemptObserver.class);
                    source = source.contextWrite(values -> values.put(
                            io.agentscope.core.model.ModelRequestObserver.class,
                            new io.agentscope.core.model.ModelRequestObserver() {
                                public Flux<io.agentscope.core.model.ChatResponse> observe(
                                        Flux<io.agentscope.core.model.ChatResponse> request,
                                        String model,
                                        String provider) {
                                    return observer.observe(
                                                    request.onErrorMap(error -> safeVisionError(messages, error))
                                                            .map(AgentScopeModelAdapter::fromSdk),
                                                    model,
                                                    provider)
                                            .map(AgentScopeModelAdapter::toSdk);
                                }

                                public boolean retryAllowed(Throwable failure) {
                                    return observer.retryAllowed(failure);
                                }
                            }));
                }
                return source.onErrorMap(error -> safeVisionError(messages, error))
                        .map(AgentScopeModelAdapter::fromSdk);
            });
        }

        // Do not let a provider's validation error echo encoded frames into traces and step history.
        private static Throwable safeVisionError(List<ChatMessage> messages, Throwable failure) {
            if (messages.isEmpty()
                    || messages.getLast().getContent().stream().noneMatch(ImageInputBlock.class::isInstance))
                return failure;
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                String detail = cause.getMessage();
                if (detail != null && (detail.contains("data:image/") || detail.contains("base64,")))
                    return new IllegalStateException("视觉模型未接受图片输入，请检查图片格式与模型的视觉能力。");
            }
            return failure;
        }

        public void close() throws Exception {
            if (sdk instanceof AutoCloseable resource) resource.close();
        }
    }

    private record EmbeddingAdapter(io.agentscope.core.embedding.EmbeddingModel sdk)
            implements EmbeddingModel, AutoCloseable {
        public String getModelName() {
            return sdk.getModelName();
        }

        public int getDimensions() {
            return sdk.getDimensions();
        }

        public Mono<EmbeddingResponse> embed(ContentBlock content) {
            return Mono.defer(() -> sdk.embed(toSdk(content)))
                    .map(value -> new EmbeddingResponse(
                            value.getEmbedding(),
                            value.getUsage() == null
                                    ? null
                                    : EmbeddingUsage.builder()
                                            .inputTokens(value.getUsage().getInputTokens())
                                            .build()));
        }

        public void close() throws Exception {
            if (sdk instanceof AutoCloseable resource) resource.close();
        }
    }

    public static io.agentscope.core.model.Model toSdk(ChatModel model) {
        return toSdk(model, null);
    }

    static io.agentscope.core.model.Model toSdk(ChatModel model, io.agentscope.core.model.GenerateOptions options) {
        if (model instanceof ChatAdapter nativeModel)
            return nativeModel.select().apply(options);
        return new io.agentscope.core.model.Model() {
            public String getModelName() {
                return model.getModelName();
            }

            public boolean observesProviderAttempts() {
                return model.observesProviderAttempts();
            }

            public int getContextWindowSize() {
                return model.getContextWindowSize();
            }

            public boolean supportsNativeStructuredOutput() {
                return model.supportsNativeStructuredOutput();
            }

            public boolean supportsNativeStructuredOutputWithTools() {
                return model.supportsNativeStructuredOutputWithTools();
            }

            public boolean supportsToolChoiceSpecific() {
                return model.supportsToolChoiceSpecific();
            }

            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return Flux.deferContextual(context -> {
                    var source = model.stream(
                            messages.stream()
                                    .map(AgentScopeModelAdapter::fromSdk)
                                    .toList(),
                            tools == null
                                    ? List.of()
                                    : tools.stream()
                                            .map(value -> ToolSchema.builder()
                                                    .name(value.getName())
                                                    .description(value.getDescription())
                                                    .parameters(value.getParameters())
                                                    .strict(value.getStrict())
                                                    .build())
                                            .toList(),
                            fromSdk(options));
                    if (context.hasKey(io.agentscope.core.model.ModelRequestObserver.class)) {
                        var observer = context.<io.agentscope.core.model.ModelRequestObserver>get(
                                io.agentscope.core.model.ModelRequestObserver.class);
                        source = source.contextWrite(
                                values -> values.put(ModelAttemptObserver.class, new ModelAttemptObserver() {
                                    public Flux<ChatResponse> observe(
                                            Flux<ChatResponse> request, String model, String provider) {
                                        return observer.observe(
                                                        request.map(AgentScopeModelAdapter::toSdk), model, provider)
                                                .map(AgentScopeModelAdapter::fromSdk);
                                    }

                                    public boolean retryAllowed(Throwable failure) {
                                        return observer.retryAllowed(failure);
                                    }
                                }));
                    }
                    return source.map(AgentScopeModelAdapter::toSdk);
                });
            }
        };
    }

    public static io.agentscope.core.embedding.EmbeddingModel toSdk(EmbeddingModel model) {
        if (model instanceof EmbeddingAdapter nativeModel) return nativeModel.sdk();
        return new io.agentscope.core.embedding.EmbeddingModel() {
            public String getModelName() {
                return model.getModelName();
            }

            public int getDimensions() {
                return model.getDimensions();
            }

            public Mono<io.agentscope.core.embedding.EmbeddingResponse> embed(
                    io.agentscope.core.message.ContentBlock content) {
                return model.embed(fromSdk(content))
                        .map(value -> new io.agentscope.core.embedding.EmbeddingResponse(
                                value.getEmbedding(),
                                value.getUsage() == null
                                        ? null
                                        : new io.agentscope.core.embedding.EmbeddingUsage(
                                                value.getUsage().getInputTokens(),
                                                value.getUsage().getInputTokens(),
                                                0)));
            }
        };
    }

    public static io.agentscope.core.message.Msg toSdk(ChatMessage value) {
        return io.agentscope.core.message.Msg.builder()
                .id(value.getId())
                .name(value.getName())
                .timestamp(value.getTimestamp())
                .usage(toSdk(value.getUsage()))
                .role(io.agentscope.core.message.MsgRole.valueOf(value.getRole().name()))
                .content(value.getContent().stream()
                        .map(AgentScopeModelAdapter::toSdk)
                        .toList())
                .metadata(plainMap(value.getMetadata()))
                .build();
    }

    public static ChatMessage fromSdk(io.agentscope.core.message.Msg value) {
        return ChatMessage.builder()
                .id(value.getId())
                .name(value.getName())
                .timestamp(value.getTimestamp())
                .usage(fromSdk(value.getUsage()))
                .role(MessageRole.valueOf(value.getRole().name()))
                .content(value.getContent().stream()
                        .map(AgentScopeModelAdapter::fromSdk)
                        .toList())
                .metadata(plainMap(value.getMetadata()))
                .build();
    }

    public static io.agentscope.core.message.ContentBlock toSdk(ContentBlock value) {
        if (value instanceof TextBlock text)
            return io.agentscope.core.message.TextBlock.builder()
                    .text(text.getText())
                    .build();
        if (value instanceof ThinkingBlock thinking)
            return io.agentscope.core.message.ThinkingBlock.builder()
                    .thinking(thinking.getThinking())
                    .metadata(plainMap(thinking.getMetadata()))
                    .build();
        if (value instanceof ImageInputBlock image)
            return new io.agentscope.core.message.ImageBlock(
                    new io.agentscope.core.message.Base64Source(image.getMediaType(), image.encodeBase64()));
        var block = (StructuredBlock) value;
        var data = new LinkedHashMap<>(block.getData());
        data.put("type", block.getType());
        return JsonUtils.mapper().convertValue(data, io.agentscope.core.message.ContentBlock.class);
    }

    public static ContentBlock fromSdk(io.agentscope.core.message.ContentBlock value) {
        if (value instanceof io.agentscope.core.message.TextBlock text)
            return TextBlock.builder().text(text.getText()).build();
        if (value instanceof io.agentscope.core.message.ThinkingBlock thinking)
            return ThinkingBlock.builder()
                    .thinking(thinking.getThinking())
                    .metadata(plainMap(thinking.getMetadata()))
                    .build();
        Map<String, Object> data = JsonUtils.mapper()
                .convertValue(value, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        String type = String.valueOf(data.remove("type"));
        return new StructuredBlock(type, data);
    }

    public static io.agentscope.core.model.ToolSchema toSdk(ToolSchema value) {
        return io.agentscope.core.model.ToolSchema.builder()
                .name(value.getName())
                .description(value.getDescription())
                .parameters(value.getParameters())
                .strict(value.getStrict())
                .build();
    }

    public static io.agentscope.core.model.GenerateOptions toSdk(ChatOptions value) {
        if (value == null) return null;
        var builder = io.agentscope.core.model.GenerateOptions.builder()
                .temperature(value.getTemperature())
                .topP(value.getTopP())
                .topK(value.getTopK())
                .maxTokens(value.getMaxTokens())
                .maxCompletionTokens(value.getMaxCompletionTokens())
                .presencePenalty(value.getPresencePenalty())
                .frequencyPenalty(value.getFrequencyPenalty())
                .seed(value.getSeed())
                .reasoningEffort(value.getReasoningEffort())
                .thinkingBudget(
                        Boolean.FALSE.equals(value.getAdditionalBodyParams().get("enable_thinking"))
                                ? null
                                : value.getThinkingBudget());
        if (value.getAdditionalBodyParams() != null)
            value.getAdditionalBodyParams().forEach(builder::additionalBodyParam);
        if (value.getExecutionConfig() != null) {
            var execution = io.agentscope.core.model.ExecutionConfig.builder();
            if (value.getExecutionConfig().getTimeout() != null)
                execution.timeout(value.getExecutionConfig().getTimeout());
            if (value.getExecutionConfig().getMaxAttempts() != null)
                execution.maxAttempts(value.getExecutionConfig().getMaxAttempts());
            builder.executionConfig(execution.build());
        }
        if (value.getToolChoice() != null)
            builder.toolChoice(
                    switch (value.getToolChoice().mode()) {
                        case AUTO -> new io.agentscope.core.model.ToolChoice.Auto();
                        case NONE -> new io.agentscope.core.model.ToolChoice.None();
                        case REQUIRED -> new io.agentscope.core.model.ToolChoice.Required();
                        case NAMED -> new io.agentscope.core.model.ToolChoice.Specific(
                                value.getToolChoice().toolName());
                    });
        if (value.getResponseFormat() != null) {
            var format = value.getResponseFormat();
            builder.responseFormat(
                    switch (format.getType()) {
                        case TEXT -> io.agentscope.core.formatter.ResponseFormat.text();
                        case JSON_OBJECT -> io.agentscope.core.formatter.ResponseFormat.jsonObject();
                        case JSON_SCHEMA -> io.agentscope.core.formatter.ResponseFormat.jsonSchema(
                                io.agentscope.core.formatter.JsonSchema.builder()
                                        .name(format.getName())
                                        .schema(format.getSchema())
                                        .strict(format.getStrict())
                                        .build());
                    });
        }
        return builder.build();
    }

    public static ChatOptions fromSdk(io.agentscope.core.model.GenerateOptions value) {
        if (value == null) return null;
        var choice = value.getToolChoice();
        ToolSelection selection = choice == null
                ? null
                : choice instanceof io.agentscope.core.model.ToolChoice.Specific named
                        ? new ToolSelection(ToolSelection.Mode.NAMED, named.toolName())
                        : new ToolSelection(
                                choice instanceof io.agentscope.core.model.ToolChoice.None
                                        ? ToolSelection.Mode.NONE
                                        : choice instanceof io.agentscope.core.model.ToolChoice.Required
                                                ? ToolSelection.Mode.REQUIRED
                                                : ToolSelection.Mode.AUTO,
                                null);
        var format = value.getResponseFormat();
        OutputFormat output = format == null
                ? null
                : OutputFormat.builder()
                        .type(
                                "json_schema".equals(format.getType())
                                        ? OutputFormat.Type.JSON_SCHEMA
                                        : "json_object".equals(format.getType())
                                                ? OutputFormat.Type.JSON_OBJECT
                                                : OutputFormat.Type.TEXT)
                        .name(
                                format.getJsonSchema() == null
                                        ? null
                                        : format.getJsonSchema().getName())
                        .schema(
                                format.getJsonSchema() == null
                                        ? null
                                        : format.getJsonSchema().getSchema())
                        .strict(
                                format.getJsonSchema() == null
                                        ? null
                                        : format.getJsonSchema().getStrict())
                        .build();
        var execution = value.getExecutionConfig();
        return ChatOptions.builder()
                .toolChoice(selection)
                .responseFormat(output)
                .executionConfig(
                        execution == null
                                ? null
                                : ExecutionOptions.builder()
                                        .timeout(execution.getTimeout())
                                        .maxAttempts(execution.getMaxAttempts())
                                        .build())
                .temperature(value.getTemperature())
                .topP(value.getTopP())
                .topK(value.getTopK())
                .maxTokens(value.getMaxTokens())
                .maxCompletionTokens(value.getMaxCompletionTokens())
                .presencePenalty(value.getPresencePenalty())
                .frequencyPenalty(value.getFrequencyPenalty())
                .seed(value.getSeed())
                .reasoningEffort(value.getReasoningEffort())
                .thinkingBudget(value.getThinkingBudget())
                .additionalBodyParams(
                        value.getAdditionalBodyParams() == null ? Map.of() : value.getAdditionalBodyParams())
                .build();
    }

    public static ChatResponse fromSdk(io.agentscope.core.model.ChatResponse value) {
        var usage = value.getUsage();
        return ChatResponse.builder()
                .id(value.getId())
                .content(
                        value.getContent() == null
                                ? List.of()
                                : value.getContent().stream()
                                        .map(AgentScopeModelAdapter::fromSdk)
                                        .toList())
                .finishReason(value.getFinishReason())
                .metadata(plainMap(value.getMetadata()))
                .usage(
                        usage == null
                                ? null
                                : ChatUsage.builder()
                                        .inputTokens(usage.getInputTokens())
                                        .outputTokens(usage.getOutputTokens())
                                        .cachedTokens(usage.getCachedTokens())
                                        .cacheCreationTokens(usage.getCacheCreationTokens())
                                        .reasoningTokens(usage.getReasoningTokens())
                                        .toolUsePromptTokens(usage.getToolUsePromptTokens())
                                        .providerTimeSeconds(usage.getTime())
                                        .build())
                .build();
    }

    public static io.agentscope.core.model.ChatResponse toSdk(ChatResponse value) {
        var usage = value.getUsage();
        return io.agentscope.core.model.ChatResponse.builder()
                .id(value.getId())
                .content(value.getContent().stream()
                        .map(AgentScopeModelAdapter::toSdk)
                        .toList())
                .finishReason(value.getFinishReason())
                .metadata(value.getMetadata())
                .usage(
                        usage == null
                                ? null
                                : io.agentscope.core.model.ChatUsage.builder()
                                        .inputTokens(usage.getInputTokens())
                                        .outputTokens(usage.getOutputTokens())
                                        .cachedTokens(usage.getCachedTokens())
                                        .cacheCreationTokens(usage.getCacheCreationTokens())
                                        .reasoningTokens(usage.getReasoningTokens())
                                        .toolUsePromptTokens(usage.getToolUsePromptTokens())
                                        .time(usage.getProviderTimeSeconds())
                                        .build())
                .build();
    }

    private static Map<String, Object> plainMap(Map<String, ?> values) {
        return values == null
                ? Map.of()
                : JsonUtils.mapper()
                        .convertValue(
                                values, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
    }

    public static ChatUsage fromSdk(io.agentscope.core.model.ChatUsage value) {
        return value == null
                ? null
                : ChatUsage.builder()
                        .inputTokens(value.getInputTokens())
                        .outputTokens(value.getOutputTokens())
                        .cachedTokens(value.getCachedTokens())
                        .cacheCreationTokens(value.getCacheCreationTokens())
                        .reasoningTokens(value.getReasoningTokens())
                        .toolUsePromptTokens(value.getToolUsePromptTokens())
                        .providerTimeSeconds(value.getTime())
                        .build();
    }

    public static io.agentscope.core.model.ChatUsage toSdk(ChatUsage value) {
        return value == null
                ? null
                : io.agentscope.core.model.ChatUsage.builder()
                        .inputTokens(value.getInputTokens())
                        .outputTokens(value.getOutputTokens())
                        .cachedTokens(value.getCachedTokens())
                        .cacheCreationTokens(value.getCacheCreationTokens())
                        .reasoningTokens(value.getReasoningTokens())
                        .toolUsePromptTokens(value.getToolUsePromptTokens())
                        .time(value.getProviderTimeSeconds())
                        .build();
    }
}
