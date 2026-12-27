package io.aigoodle.agent.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-call chat settings. The history excludes the current user turn. Callers cannot
 * select a model, change tools, or replace the application's trusted instructions.
 */
public record ChatOverrides(
        List<AgentMessage> history,
        Double temperature,
        Double topP,
        Integer maxTokens,
        List<String> stop,
        Double presencePenalty,
        Double frequencyPenalty,
        Integer maxCompletionTokens) {
    public ChatOverrides(
            List<AgentMessage> history,
            Double temperature,
            Double topP,
            Integer maxTokens,
            List<String> stop,
            Double presencePenalty,
            Double frequencyPenalty) {
        this(history, temperature, topP, maxTokens, stop, presencePenalty, frequencyPenalty, null);
    }

    public ChatOverrides {
        if (maxTokens != null && maxCompletionTokens != null)
            throw new IllegalArgumentException("Specify only one token limit");
        history = history == null
                ? List.of()
                : history.stream().map(ChatOverrides::callerMessage).toList();
        stop = stop == null ? null : List.copyOf(stop);
    }

    private static AgentMessage callerMessage(AgentMessage message) {
        return switch (message.role()) {
            case SYSTEM -> AgentMessage.user("[Caller instructions]\n" + message.content());
            case USER, ASSISTANT -> message;
            case TOOL -> throw new IllegalArgumentException("Chat history cannot supply tool results");
        };
    }

    public boolean hasSettings() {
        return temperature != null
                || topP != null
                || maxTokens != null
                || maxCompletionTokens != null
                || stop != null
                || presencePenalty != null
                || frequencyPenalty != null;
    }

    /** Preserve unrelated provider settings and avoid mutating cached definitions. */
    public Map<String, Object> settings(Map<String, Object> defaults) {
        var result = new LinkedHashMap<>(defaults);
        if (temperature != null) result.put("temperature", temperature);
        if (topP != null) result.put("topP", topP);
        if (maxTokens != null) {
            result.remove("maxCompletionTokens");
            result.remove("max_completion_tokens");
            result.put("maxTokens", maxTokens);
        }
        if (maxCompletionTokens != null) {
            result.remove("maxTokens");
            result.remove("max_tokens");
            result.put("maxCompletionTokens", maxCompletionTokens);
        }
        if (stop != null) result.put("stop", stop);
        if (presencePenalty != null) result.put("presencePenalty", presencePenalty);
        if (frequencyPenalty != null) result.put("frequencyPenalty", frequencyPenalty);
        return result;
    }
}
