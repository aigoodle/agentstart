package io.aigoodle.ai.chat;

@lombok.Value
@lombok.Builder
public class ExecutionOptions {
    java.time.Duration timeout;
    Integer maxAttempts;
}
