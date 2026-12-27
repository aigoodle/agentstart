package io.aigoodle.telemetry.otlp;

import io.aigoodle.telemetry.api.RunUpdate;
import io.opentelemetry.proto.trace.v1.Span;
import java.util.Map;

/**
 * One independent destination. Implementations enqueue locally and never wait for a network response.
 * The shared span contains no message bodies. Only trusted repository adapters use private update data.
 */
public interface OtlpTarget {
    String name();

    default boolean accepts(String tenant) {
        return true;
    }

    default boolean revisions() {
        return false;
    }

    void offer(Span shared, RunUpdate update);

    Map<String, Object> health();
}
