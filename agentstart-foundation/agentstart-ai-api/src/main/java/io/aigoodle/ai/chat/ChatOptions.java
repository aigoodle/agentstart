package io.aigoodle.ai.chat;
/** Platform generation settings; request overrides never reset unspecified endpoint policies. */
@lombok.Value
@lombok.Builder(toBuilder = true)
public class ChatOptions {
    Double temperature, topP, presencePenalty, frequencyPenalty;
    Integer topK, maxTokens, maxCompletionTokens, thinkingBudget;
    Long seed;
    String reasoningEffort;
    ExecutionOptions executionConfig;
    OutputFormat responseFormat;
    ToolSelection toolChoice;
    java.util.Map<String, Object> additionalBodyParams;

    public java.util.Map<String, Object> getAdditionalBodyParams() {
        return additionalBodyParams == null ? java.util.Map.of() : additionalBodyParams;
    }

    public static class ChatOptionsBuilder {
        public ChatOptionsBuilder additionalBodyParams(java.util.Map<String, Object> values) {
            this.additionalBodyParams =
                    values == null ? java.util.Map.of() : io.aigoodle.ai.util.ValueData.snapshot(values);
            return this;
        }

        public ChatOptionsBuilder additionalBodyParam(String name, Object value) {
            var body = new java.util.LinkedHashMap<String, Object>();
            if (additionalBodyParams != null) body.putAll(additionalBodyParams);
            body.put(name, value);
            return additionalBodyParams(body);
        }
    }

    public static ChatOptions mergeOptions(ChatOptions request, ChatOptions defaults) {
        if (request == null) return defaults;
        if (defaults == null) return request;
        var builder = defaults.toBuilder();
        if (request.temperature != null) builder.temperature(request.temperature);
        if (request.topP != null) builder.topP(request.topP);
        if (request.topK != null) builder.topK(request.topK);
        if (request.maxTokens != null) builder.maxTokens(request.maxTokens);
        if (request.maxCompletionTokens != null) builder.maxCompletionTokens(request.maxCompletionTokens);
        if (request.presencePenalty != null) builder.presencePenalty(request.presencePenalty);
        if (request.frequencyPenalty != null) builder.frequencyPenalty(request.frequencyPenalty);
        if (request.thinkingBudget != null) builder.thinkingBudget(request.thinkingBudget);
        if (request.seed != null) builder.seed(request.seed);
        if (request.reasoningEffort != null) builder.reasoningEffort(request.reasoningEffort);
        if (request.responseFormat != null) builder.responseFormat(request.responseFormat);
        if (request.toolChoice != null) builder.toolChoice(request.toolChoice);
        var body = new java.util.LinkedHashMap<>(defaults.getAdditionalBodyParams());
        body.putAll(request.getAdditionalBodyParams());
        builder.additionalBodyParams(body);
        if (request.executionConfig != null) {
            var base = defaults.executionConfig;
            builder.executionConfig(ExecutionOptions.builder()
                    .timeout(
                            request.executionConfig.getTimeout() != null
                                    ? request.executionConfig.getTimeout()
                                    : base == null ? null : base.getTimeout())
                    .maxAttempts(
                            request.executionConfig.getMaxAttempts() != null
                                    ? request.executionConfig.getMaxAttempts()
                                    : base == null ? null : base.getMaxAttempts())
                    .build());
        }
        return builder.build();
    }
}
