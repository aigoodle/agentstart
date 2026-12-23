package io.aigoodle.agent.api;

/** Cache/reasoning counts are subsets of input/output and must not be added to total again. */
public record AgentUsage(
        long inputTokens,
        long outputTokens,
        long cachedTokens,
        long cacheCreationTokens,
        long reasoningTokens,
        long toolUsePromptTokens,
        long modelCalls) {
    public static final AgentUsage ZERO = new AgentUsage(0, 0, 0, 0, 0, 0, 0);

    @com.fasterxml.jackson.annotation.JsonProperty(
            value = "totalTokens",
            access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public long totalTokens() {
        return inputTokens + outputTokens;
    }

    public AgentUsage plus(AgentUsage value) {
        return new AgentUsage(
                inputTokens + value.inputTokens,
                outputTokens + value.outputTokens,
                cachedTokens + value.cachedTokens,
                cacheCreationTokens + value.cacheCreationTokens,
                reasoningTokens + value.reasoningTokens,
                toolUsePromptTokens + value.toolUsePromptTokens,
                modelCalls + value.modelCalls);
    }
}
