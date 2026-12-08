package io.aigoodle.telemetry.api;

import java.util.Map;

@FunctionalInterface
public interface ObservationDeliveryStatus {
    Map<String, Object> health();
}
