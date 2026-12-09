package io.aigoodle.model.options;

import io.aigoodle.ai.chat.ChatOptions;
import java.util.Map;

/** Platform generation settings, independent of transport and orchestration framework. */
public final class ChatOptionsFactory {
    private ChatOptionsFactory() {}

    public static ChatOptions buildFromSettings(String provider, String model, Map<String, Object> settings) {
        return settings == null || settings.isEmpty() ? null : ModelOptions.build(provider, settings);
    }

    public static String resolveThinkingMode(Map<String, Object> settings) {
        return ModelOptions.resolveThinkingMode(settings);
    }
}
