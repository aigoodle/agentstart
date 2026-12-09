package io.aigoodle.model.options;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ModelOptionsTest {
    @Test
    void requestOverridesDoNotResetEndpointRetryPolicyAndThinkingIsVendorSpecific() {
        var defaults =
                ModelOptions.build("qwen", Map.of("temperature", 0.6, "readTimeoutSeconds", 45, "maxAttempts", 2));
        var override = ModelOptions.build("qwen", Map.of("temperature", 0.1, "thinkingMode", "disabled"));
        var merged = io.aigoodle.ai.chat.ChatOptions.mergeOptions(override, defaults);
        assertEquals(Duration.ofSeconds(45), merged.getExecutionConfig().getTimeout());
        assertEquals(2, merged.getExecutionConfig().getMaxAttempts());
        assertEquals(0.1, merged.getTemperature());
        assertEquals(false, merged.getAdditionalBodyParams().get("enable_thinking"));
        assertEquals(
                false,
                ModelOptions.build("ollama", Map.of("thinkingMode", "disabled"))
                        .getAdditionalBodyParams()
                        .get("think"));
        assertEquals(
                "low",
                ModelOptions.build("openai", Map.of("thinkingMode", "disabled")).getReasoningEffort());
    }
}
