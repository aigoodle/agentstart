package io.aigoodle.telemetry.api;

import java.util.*;

public record TraceContext(UUID runId, UUID traceId, String dottedOrder, Map<String, Object> metadata) {
    public TraceContext {
        metadata = metadata == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    }
}
