package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.TelemetryJson;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Same query contract for embedded storage and a standalone collector; API keys never reach a browser. */
public final class RemoteObservationClient implements ObservationSink, ObservationQueryService {
    private final String endpoint, key;
    private final Map<String, String> tenantKeys;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public RemoteObservationClient(String endpoint, String key, Map<String, String> tenantKeys) {
        this.endpoint = endpoint.replaceAll("/$", "");
        URI uri = URI.create(endpoint);
        if (!Set.of("http", "https").contains(uri.getScheme()))
            throw new IllegalArgumentException("Collector endpoint must use HTTP(S)");
        this.key = key;
        this.tenantKeys = Map.copyOf(tenantKeys == null ? Map.of() : tenantKeys);
    }

    private String key(String tenant) {
        String selected = tenantKeys.getOrDefault(tenant, key);
        if (selected == null || selected.isBlank())
            throw new IllegalArgumentException("Collector API key is not configured for tenant");
        return selected;
    }

    public void accept(List<RunUpdate> updates) {
        Map<String, List<RunUpdate>> groups = new LinkedHashMap<>();
        for (var update : updates) {
            Object tenant = update.run().metadata().get("tenant_id");
            if (tenant == null) throw new IllegalArgumentException("tenant_id is required");
            groups.computeIfAbsent(tenant.toString(), ignored -> new ArrayList<>())
                    .add(update);
        }
        groups.forEach((tenant, batch) -> send(tenant, "POST", "/v1/runs/batch", Map.of("updates", batch), false));
    }

    public RunPage query(RunQuery query) {
        if (!query.rootsOnly() || query.traceId() != null)
            throw new IllegalArgumentException("Use trace() for trace children");
        String path = "/v1/traces?limit=" + query.limit() + "&offset=" + query.offset();
        if (query.appId() != null) path += "&app_id=" + encode(query.appId());
        if (query.conversationId() != null) path += "&conversation_id=" + encode(query.conversationId());
        if (query.status() != null) path += "&status=" + encode(query.status());
        RunPage page = TelemetryJson.read(send(query.tenantId(), "GET", path, null, false), RunPage.class);
        page.items().forEach(run -> verifyTenant(query.tenantId(), run));
        return page;
    }

    public Optional<RunData> find(String tenant, UUID id) {
        String body = send(tenant, "GET", "/v1/runs/" + id, null, true);
        if (body == null) return Optional.empty();
        RunData run = TelemetryJson.read(body, RunData.class);
        verifyTenant(tenant, run);
        return Optional.of(run);
    }

    public List<RunData> trace(String tenant, UUID id) {
        List<RunData> runs = Arrays.asList(
                TelemetryJson.read(send(tenant, "GET", "/v1/traces/" + id, null, false), RunData[].class));
        runs.forEach(run -> verifyTenant(tenant, run));
        return runs;
    }

    private static void verifyTenant(String tenant, RunData run) {
        if (!tenant.equals(run.metadata().get("tenant_id")))
            throw new IllegalStateException("Collector returned a different tenant");
    }

    private String send(String tenant, String method, String path, Object body, boolean allow404) {
        var request = HttpRequest.newBuilder(URI.create(endpoint + path))
                .timeout(Duration.ofSeconds(10))
                .header("X-Api-Key", key(tenant));
        if (body == null) request.GET();
        else
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(TelemetryJson.write(body)));
        try {
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (allow404 && response.statusCode() == 404) return null;
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new IllegalStateException("Collector returned HTTP " + response.statusCode());
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Collector request interrupted", e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Collector unavailable", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
