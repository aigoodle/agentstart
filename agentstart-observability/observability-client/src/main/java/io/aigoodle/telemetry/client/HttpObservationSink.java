package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.api.ObservationSink;
import io.aigoodle.telemetry.api.RunUpdate;
import java.util.List;
import java.util.Map;

/** Single-key write-only facade sharing the collector's OTLP transport. */
public final class HttpObservationSink implements ObservationSink {
    private final RemoteObservationClient client;

    public HttpObservationSink(String endpoint, String apiKey) {
        if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("Collector API key is required");
        client = new RemoteObservationClient(endpoint, apiKey, Map.of());
    }

    @Override
    public void accept(List<RunUpdate> updates) {
        client.accept(updates);
    }
}
