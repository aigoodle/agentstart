package io.aigoodle.ai.chat;

public interface ModelAttemptObserver {
    reactor.core.publisher.Flux<ChatResponse> observe(
            reactor.core.publisher.Flux<ChatResponse> response, String model, String provider);

    default boolean retryAllowed(Throwable failure) {
        return true;
    }
}
