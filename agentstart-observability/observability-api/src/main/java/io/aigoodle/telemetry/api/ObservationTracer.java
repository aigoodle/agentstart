package io.aigoodle.telemetry.api;

import java.util.Map;

@FunctionalInterface
public interface ObservationTracer {
    ObservationTracer NOOP = (name, type, inputs, metadata) -> ObservationRun.NOOP;

    ObservationRun start(String name, RunType type, Map<String, Object> inputs, Map<String, Object> metadata);
}
