package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.TelemetryJson;
import io.aigoodle.telemetry.otlp.OtlpSnapshotCodec;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Same query contract for embedded storage and a standalone collector; API keys never reach a browser. */
public final class RemoteObservationClient implements ObservationRepository {
    private static final String PROTOBUF = "application/x-protobuf";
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
        if (tenant == null || tenant.isBlank()) throw new IllegalArgumentException("tenant_id is required");
        String selected = tenantKeys.getOrDefault(tenant, key);
        if (selected == null || selected.isBlank())
            throw new IllegalArgumentException("Collector API key is not configured for tenant");
        return selected;
    }

    @Override
    public void accept(List<RunUpdate> updates) {
        Map<String, List<RunUpdate>> groups = new LinkedHashMap<>();
        for (var update : updates) {
            String tenant = Objects.toString(update.run().metadata().get("tenant_id"), "");
            if (tenant.isBlank()) throw new IllegalArgumentException("tenant_id is required");
            groups.computeIfAbsent(tenant, ignored -> new ArrayList<>()).add(update);
        }
        groups.forEach((tenant, batch) -> sendOtlp(tenant, OtlpSnapshotCodec.encode("agentstart", batch)));
    }

    /** Submit a prepared OTLP snapshot without translating it back to run updates. */
    public void sendOtlp(String tenant, ExportTraceServiceRequest request) {
        var post = request(tenant, "/v1/traces")
                .header("Content-Type", PROTOBUF)
                .header("Accept", PROTOBUF)
                .POST(HttpRequest.BodyPublishers.ofByteArray(request.toByteArray()))
                .build();
        var response = send(post, HttpResponse.BodyHandlers.ofByteArray(), false);
        if (response.statusCode() != 200
                || response.headers()
                        .firstValue("Content-Type")
                        .filter(type -> !PROTOBUF.equalsIgnoreCase(type.split(";", 2)[0].strip()))
                        .isPresent()) throw new IllegalStateException("Invalid OTLP response");
        try {
            long rejected = ExportTraceServiceResponse.parseFrom(response.body())
                    .getPartialSuccess()
                    .getRejectedSpans();
            if (rejected < 0) throw new IllegalStateException("Invalid OTLP rejection count");
            if (rejected > 0) throw new PartialSuccessException(rejected);
        } catch (com.google.protobuf.InvalidProtocolBufferException invalid) {
            throw new IllegalStateException("Invalid OTLP response");
        }
    }

    /** Partial acceptance is terminal. The protocol provides a count, not the rejected span identities. */
    public static final class PartialSuccessException extends IllegalStateException {
        private final long rejectedSpans;

        private PartialSuccessException(long rejectedSpans) {
            super("OTLP collector rejected " + rejectedSpans + " spans");
            this.rejectedSpans = rejectedSpans;
        }

        public long rejectedSpans() {
            return rejectedSpans;
        }
    }

    public RunPage query(RunQuery query) {
        if (!query.rootsOnly() || query.traceId() != null)
            throw new IllegalArgumentException("Use trace() for trace children");
        String path = "/v1/traces?limit=" + query.limit() + "&offset=" + query.offset();
        if (query.appId() != null) path += "&app_id=" + encode(query.appId());
        if (query.conversationId() != null) path += "&conversation_id=" + encode(query.conversationId());
        if (query.status() != null) path += "&status=" + encode(query.status());
        RunPage page = TelemetryJson.read(get(query.tenantId(), path, false), RunPage.class);
        page.items().forEach(run -> verifyTenant(query.tenantId(), run));
        return page;
    }

    public Optional<RunData> find(String tenant, UUID id) {
        String body = get(tenant, "/v1/runs/" + id, true);
        if (body == null) return Optional.empty();
        RunData run = TelemetryJson.read(body, RunData.class);
        verifyTenant(tenant, run);
        return Optional.of(run);
    }

    public List<RunData> trace(String tenant, UUID id) {
        List<RunData> runs = Arrays.asList(TelemetryJson.read(get(tenant, "/v1/traces/" + id, false), RunData[].class));
        runs.forEach(run -> verifyTenant(tenant, run));
        return runs;
    }

    private static void verifyTenant(String tenant, RunData run) {
        if (!tenant.equals(run.metadata().get("tenant_id")))
            throw new IllegalStateException("Collector returned a different tenant");
    }

    private HttpRequest.Builder request(String tenant, String path) {
        String credential = key(tenant);
        try {
            return HttpRequest.newBuilder(URI.create(endpoint + path))
                    .timeout(Duration.ofSeconds(10))
                    .header("X-Api-Key", credential);
        } catch (IllegalArgumentException invalid) {
            // JDK header validation may include the credential in its exception message.
            throw new IllegalArgumentException("Invalid collector endpoint or API key");
        }
    }

    private String get(String tenant, String path, boolean allow404) {
        var response = send(request(tenant, path).GET().build(), HttpResponse.BodyHandlers.ofString(), allow404);
        return response.statusCode() == 404 ? null : response.body();
    }

    /** A non-retryable OTLP rejection must not stall subsequent durable batches. */
    public static final class RejectedBatchException extends IllegalStateException {
        private final int status;

        private RejectedBatchException(int status) {
            super("Collector returned HTTP " + status);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler, boolean allow404) {
        try {
            var response = http.send(request, handler);
            if (allow404 && response.statusCode() == 404) return response;
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                if ("POST".equals(request.method())
                        && !Set.of(429, 502, 503, 504).contains(response.statusCode()))
                    throw new RejectedBatchException(response.statusCode());
                throw new IllegalStateException("Collector returned HTTP " + response.statusCode());
            }
            return response;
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
