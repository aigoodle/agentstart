package io.aigoodle.completion.dto.openai;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Public errors never include runtime diagnostics, tool inputs, or approval credentials. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OpenAIErrorResponse(
        Error error,
        @JsonProperty("conversation_id") String conversationId,
        @JsonProperty("run_id") String runId,
        OpenAIUsage usage) {

    public record Error(String message, String type, String code, String param) {}
}
