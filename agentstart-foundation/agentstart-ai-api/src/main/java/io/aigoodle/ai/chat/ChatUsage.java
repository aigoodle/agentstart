package io.aigoodle.ai.chat;
/** Cache and reasoning counts are subsets of input/output, never added to total twice. */
@lombok.Value
@lombok.Builder
public class ChatUsage {
    int inputTokens, outputTokens, cachedTokens, cacheCreationTokens, reasoningTokens, toolUsePromptTokens;
    double providerTimeSeconds;

    @com.fasterxml.jackson.annotation.JsonCreator
    public ChatUsage(
            @com.fasterxml.jackson.annotation.JsonProperty("inputTokens") int inputTokens,
            @com.fasterxml.jackson.annotation.JsonProperty("outputTokens") int outputTokens,
            @com.fasterxml.jackson.annotation.JsonProperty("cachedTokens") int cachedTokens,
            @com.fasterxml.jackson.annotation.JsonProperty("cacheCreationTokens") int cacheCreationTokens,
            @com.fasterxml.jackson.annotation.JsonProperty("reasoningTokens") int reasoningTokens,
            @com.fasterxml.jackson.annotation.JsonProperty("toolUsePromptTokens") int toolUsePromptTokens,
            @com.fasterxml.jackson.annotation.JsonProperty("providerTimeSeconds") double providerTimeSeconds) {
        if (inputTokens < 0
                || outputTokens < 0
                || cachedTokens < 0
                || cacheCreationTokens < 0
                || reasoningTokens < 0
                || toolUsePromptTokens < 0) throw new IllegalArgumentException("Negative token usage");
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
        this.cachedTokens = cachedTokens;
        this.cacheCreationTokens = cacheCreationTokens;
        this.reasoningTokens = reasoningTokens;
        this.toolUsePromptTokens = toolUsePromptTokens;
        this.providerTimeSeconds = providerTimeSeconds;
    }

    @com.fasterxml.jackson.annotation.JsonProperty(
            access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public int getTotalTokens() {
        return inputTokens + outputTokens;
    }
}
