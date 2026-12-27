package io.aigoodle.model.options;

import io.aigoodle.ai.chat.ChatOptions;
import io.aigoodle.ai.chat.ExecutionOptions;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Converts persisted vendor-neutral settings into platform generation options. */
public final class ModelOptions {
    private ModelOptions() {}

    public static String resolveThinkingMode(Map<String, Object> settings) {
        return new ChatSettingValues(settings == null ? Map.of() : settings).thinkingMode();
    }

    public static ChatOptions build(Map<String, Object> settings) {
        return build("", settings);
    }

    /** Read only numeric settings. Never copy endpoint properties or provider extras into a trace. */
    public static ChatOptions samplingOptions(Map<String, Object> settings) {
        var values = new ChatSettingValues(settings == null ? Map.of() : settings);
        var b = ChatOptions.builder();
        var temperature = values.decimal("temperature");
        if (temperature != null) b.temperature(temperature);
        var topP = values.decimal("topP", "top_p");
        if (topP != null) b.topP(topP);
        var topK = values.integer("topK", "top_k");
        if (topK != null) b.topK(topK);
        var maxTokens = values.integer("maxTokens", "max_tokens");
        if (maxTokens != null) b.maxTokens(maxTokens);
        var completion = values.integer("maxCompletionTokens", "max_completion_tokens");
        if (completion != null) b.maxCompletionTokens(completion);
        var presence = values.decimal("presencePenalty", "presence_penalty");
        if (presence != null) b.presencePenalty(presence);
        var frequency = values.decimal("frequencyPenalty", "frequency_penalty");
        if (frequency != null) b.frequencyPenalty(frequency);
        var seed = values.integer("seed");
        if (seed != null) b.seed(seed.longValue());
        return b.build();
    }

    /** Later layers override earlier defaults, including either spelling of the output limit. */
    public static Map<String, Object> samplingParameters(ChatOptions... layers) {
        var values = new LinkedHashMap<String, Object>();
        for (var options : layers) {
            if (options == null) continue;
            put(values, "temperature", options.getTemperature());
            put(values, "top_p", options.getTopP());
            put(values, "top_k", options.getTopK());
            put(values, "max_tokens", options.getMaxCompletionTokens() != null
                    ? options.getMaxCompletionTokens() : options.getMaxTokens());
            put(values, "frequency_penalty", options.getFrequencyPenalty());
            put(values, "presence_penalty", options.getPresencePenalty());
            put(values, "seed", options.getSeed());
        }
        return Map.copyOf(values);
    }

    private static void put(Map<String, Object> values, String name, Number value) {
        if (value != null && Double.isFinite(value.doubleValue())) values.put(name, value);
    }

    public static ChatOptions build(String providerName, Map<String, Object> settings) {
        var values = new ChatSettingValues(settings == null ? Map.of() : settings);
        var b = samplingOptions(settings).toBuilder();
        var stop = values.stringList("stop", "stop_sequences");
        if (stop != null) b.additionalBodyParam("stop", stop);
        Object extras = values.first("extraBody", "extra_body");
        if (extras instanceof Map<?, ?> map) map.forEach((key, value) -> b.additionalBodyParam(key.toString(), value));
        var thinkingBudget = values.integer("thinkingBudget", "thinking_budget");
        if (thinkingBudget != null) b.thinkingBudget(thinkingBudget);
        var webSearch = values.bool("enableWebSearch", "enable_web_search");
        if (webSearch != null) b.additionalBodyParam("enable_search", webSearch);
        var repetition = values.decimal("repetitionPenalty", "repetition_penalty");
        if (repetition != null) b.additionalBodyParam("repetition_penalty", repetition);
        String mode = values.thinkingMode();
        String provider = providerName == null ? "" : providerName.toLowerCase(Locale.ROOT);
        if (mode != null) {
            switch (provider) {
                case "qwen", "dashscope" -> b.additionalBodyParam("enable_thinking", "enabled".equals(mode));
                case "deepseek", "moonshot", "kimi", "zhipu", "glm", "bigmodel", "volcengine", "doubao", "ark" -> b
                        .additionalBodyParam("thinking", Map.of("type", mode));
                case "ollama" -> b.additionalBodyParam("think", "enabled".equals(mode));
                case "openai" -> b.reasoningEffort("enabled".equals(mode) ? "medium" : "low");
                default -> {}
            }
        }
        Object effort = values.first("reasoningEffort", "reasoning_effort");
        if (effort != null) b.reasoningEffort(effort.toString());
        var seconds = values.integer("readTimeoutSeconds", "read_timeout_seconds");
        var attempts = values.integer("maxAttempts", "max_attempts");
        if (seconds != null || attempts != null) {
            var execution = ExecutionOptions.builder();
            if (seconds != null && seconds > 0) execution.timeout(Duration.ofSeconds(seconds));
            if (attempts != null && attempts > 0) execution.maxAttempts(attempts);
            b.executionConfig(execution.build());
        }
        return b.build();
    }
}
