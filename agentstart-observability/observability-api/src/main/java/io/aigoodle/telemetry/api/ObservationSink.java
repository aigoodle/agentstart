package io.aigoodle.telemetry.api;

import java.util.List;

@FunctionalInterface
public interface ObservationSink {
    void accept(List<RunUpdate> updates);
}
