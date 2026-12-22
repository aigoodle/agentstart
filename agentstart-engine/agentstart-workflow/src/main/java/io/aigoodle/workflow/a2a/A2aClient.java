package io.aigoodle.workflow.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.common.util.JsonUtils;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/** A2A 1.0 HTTP+JSON text binding. Only a provisioned endpoint can receive a message. */
public final class A2aClient {
    private static final String MEDIA = "application/a2a+json";
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final Map<String, Map<String, A2aProperties.Peer>> peers = new LinkedHashMap<>();

    public record View(String id, String name) {}

    public record Reply(String text, String taskId, String contextId) {}

    public A2aClient(A2aProperties properties) {
        for (var peer : properties.peers()) {
            URI uri = URI.create(peer.baseUrl());
            if (peer.tenantId() == null
                    || peer.tenantId().isBlank()
                    || !peer.id().matches("[A-Za-z0-9_-]{1,80}")
                    || uri.getHost() == null
                    || uri.getUserInfo() != null
                    || uri.getQuery() != null
                    || uri.getFragment() != null
                    || !("https".equals(uri.getScheme())
                            || ("http".equals(uri.getScheme())
                                    && Set.of("127.0.0.1", "[::1]").contains(uri.getHost()))))
                throw new IllegalArgumentException("Invalid A2A peer configuration");
            if (peers.computeIfAbsent(peer.tenantId(), k -> new LinkedHashMap<>())
                            .putIfAbsent(peer.id(), peer)
                    != null) throw new IllegalArgumentException("Duplicate A2A peer");
        }
    }

    public List<View> list(String tenant) {
        return peers.getOrDefault(tenant, Map.of()).values().stream()
                .map(p -> new View(p.id(), p.name() == null ? p.id() : p.name()))
                .toList();
    }

    public Reply send(String tenant, String peerId, String messageId, String query, long timeoutMillis) {
        var peer = peer(tenant, peerId);
        String body = JsonUtils.toJson(Map.of(
                "message",
                Map.of("role", "ROLE_USER", "messageId", messageId, "parts", List.of(Map.of("text", query))),
                "configuration",
                Map.of("acceptedOutputModes", List.of("text/plain"))));
        var envelope = exchange(peer, "/message:send", body, timeoutMillis);
        if (envelope.has("message")) {
            var message = envelope.path("message");
            if (!"ROLE_AGENT".equals(message.path("role").asText()))
                throw new IllegalStateException("Invalid A2A role");
            return reply(text(message), null, message);
        }
        return task(envelope.path("task"), null);
    }

    public Reply fetch(String tenant, String peerId, String taskId, long timeoutMillis) {
        return task(exchange(peer(tenant, peerId), "/tasks/" + validId(taskId), null, timeoutMillis), taskId);
    }

    public void cancel(String tenant, String peerId, String taskId) {
        exchange(peer(tenant, peerId), "/tasks/" + validId(taskId) + ":cancel", "{}", 2000);
    }

    private A2aProperties.Peer peer(String tenant, String peerId) {
        var peer = peers.getOrDefault(tenant, Map.of()).get(peerId);
        if (peer == null) throw new IllegalArgumentException("Unknown A2A peer");
        return peer;
    }

    private static String validId(String id) {
        if (id == null || !id.matches("[a-zA-Z0-9_-]{1,200}")) throw new IllegalStateException("Invalid A2A task id");
        return id;
    }

    private static Reply task(JsonNode task, String expectedId) {
        String id = validId(task.path("id").asText(""));
        if (expectedId != null && !expectedId.equals(id)) throw new IllegalStateException("Mismatched A2A task id");
        var status = task.path("status");
        String state = status.path("state").asText("");
        if ("TASK_STATE_COMPLETED".equals(state)) {
            var parts = new StringJoiner("\n");
            for (var artifact : task.path("artifacts")) {
                var text = text(artifact);
                if (!text.isBlank()) parts.add(text);
            }
            return reply(parts.length() > 0 ? parts.toString() : text(status.path("message")), id, task);
        }
        if (!Set.of("TASK_STATE_SUBMITTED", "TASK_STATE_WORKING").contains(state))
            throw new IllegalStateException("A2A task " + id + " ended or requires external input: " + state);
        return new Reply(null, id, task.path("contextId").asText(null));
    }

    private static Reply reply(String text, String id, JsonNode object) {
        if (text.isBlank()) throw new IllegalStateException("A2A response has no text");
        return new Reply(text, id, object.path("contextId").asText(null));
    }

    private static String text(JsonNode object) {
        var out = new StringBuilder();
        for (var part : object.path("parts"))
            if (part.path("text").isTextual()) out.append(part.path("text").asText());
        return out.toString();
    }

    private JsonNode exchange(A2aProperties.Peer peer, String path, String body, long timeoutMillis) {
        if (timeoutMillis <= 0) throw new IllegalStateException("A2A deadline exceeded");
        var request = HttpRequest.newBuilder(URI.create(peer.baseUrl().replaceFirst("/+$", "") + path))
                .header("A2A-Version", "1.0")
                .header("Accept", MEDIA + ", application/json")
                .timeout(Duration.ofMillis(timeoutMillis));
        if (peer.bearerToken() != null && !peer.bearerToken().isBlank())
            request.header("Authorization", "Bearer " + peer.bearerToken());
        if (body != null) request.header("Content-Type", MEDIA).POST(HttpRequest.BodyPublishers.ofString(body));
        var bytes = new java.io.ByteArrayOutputStream();
        var future = http.sendAsync(
                request.build(),
                HttpResponse.BodyHandlers.ofByteArrayConsumer(chunk -> chunk.ifPresent(data -> {
                    if (data.length > 2_000_000 - bytes.size())
                        throw new IllegalStateException("A2A response too large");
                    bytes.writeBytes(data);
                })));
        try {
            var response = future.get(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (response.statusCode() / 100 != 2) throw new IllegalStateException("A2A HTTP " + response.statusCode());
            return JsonUtils.readTree(bytes.toString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("A2A interrupted, verify remote status");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            throw new IllegalStateException("A2A transport failure, verify remote status", e);
        }
    }
}
