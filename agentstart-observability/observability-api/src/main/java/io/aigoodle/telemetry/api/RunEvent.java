package io.aigoodle.telemetry.api;

import java.time.Instant;
import java.util.Map;

public record RunEvent(String name, Instant time, Map<String, Object> kwargs) {
    public RunEvent {
        if (name == null || name.isBlank() || time == null)
            throw new IllegalArgumentException("Event name and time are required");
        kwargs = kwargs == null ? Map.of() : kwargs;
    }
}
