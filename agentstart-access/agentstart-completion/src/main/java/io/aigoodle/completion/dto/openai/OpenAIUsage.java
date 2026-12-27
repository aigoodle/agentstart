package io.aigoodle.completion.dto.openai;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.aigoodle.agent.api.AgentUsage;

/** No usage is emitted when the provider did not report token counts. */
public record OpenAIUsage(
        @JsonProperty("prompt_tokens") long promptTokens,
        @JsonProperty("completion_tokens") long completionTokens,
        @JsonProperty("total_tokens") long totalTokens) {

    public static OpenAIUsage from(AgentUsage usage) {
        return usage == null || usage.totalTokens() <= 0
                ? null
                : new OpenAIUsage(usage.inputTokens(), usage.outputTokens(), usage.totalTokens());
    }
}
