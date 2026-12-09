package io.aigoodle.ai.chat;
/** Streaming chunks contain deltas; the latest non-null usage is the total for one request. */
public interface ChatModel {
    reactor.core.publisher.Flux<ChatResponse> stream(
            java.util.List<ChatMessage> messages, java.util.List<ToolSchema> tools, ChatOptions options);

    String getModelName();

    default boolean observesProviderAttempts() {
        return false;
    }

    default boolean supportsNativeStructuredOutput() {
        return false;
    }

    default boolean supportsNativeStructuredOutputWithTools() {
        return supportsNativeStructuredOutput();
    }

    default boolean supportsToolChoiceSpecific() {
        return false;
    }

    default int getContextWindowSize() {
        return 0;
    }
}
