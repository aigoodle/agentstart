package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.TelemetryJson;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

public final class HttpObservationSink implements ObservationSink {
    private final URI endpoint;
    private final String apiKey;
    private final HttpClient client =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public HttpObservationSink(String endpoint, String apiKey) {
        this.endpoint = URI.create(endpoint.replaceAll("/$", "") + "/v1/runs/batch");
        if (!Set.of("http", "https").contains(this.endpoint.getScheme()))
            throw new IllegalArgumentException("Endpoint must use HTTP(S)");
        if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("Collector API key is required");
        this.apiKey = apiKey;
    }

    public void accept(List<RunUpdate> updates) {
        var request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("X-Api-Key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(TelemetryJson.write(Map.of("updates", updates))))
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new IllegalStateException("Collector returned HTTP " + response.statusCode());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Export interrupted", e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Collector unavailable", e);
        }
    }
}
