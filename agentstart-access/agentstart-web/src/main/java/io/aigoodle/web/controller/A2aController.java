package io.aigoodle.web.controller;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.workflow.a2a.A2aClient;
import io.aigoodle.workflow.a2a.A2aProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Opt-in synchronous text interface. Each export is bound to one operator-managed service identity. */
@RestController
@ConditionalOnBean({A2aClient.class, AgentVersionService.class, AgentRuntimeRegistry.class})
public class A2aController {
    private final A2aClient client;
    private final AgentVersionService versions;
    private final AgentRuntimeRegistry runtime;
    private final Map<String, A2aProperties.Export> exports = new HashMap<>();

    public A2aController(
            A2aClient client, A2aProperties properties, AgentVersionService versions, AgentRuntimeRegistry runtime) {
        this.client = client;
        this.versions = versions;
        this.runtime = runtime;
        for (var spec : properties.exports()) {
            if (java.util.stream.Stream.of(
                                    spec.id(),
                                    spec.userId(),
                                    spec.tenantId(),
                                    spec.versionId(),
                                    spec.appId(),
                                    spec.bearerToken(),
                                    spec.name(),
                                    spec.publicUrl())
                            .anyMatch(value -> value == null || value.isBlank())
                    || !spec.id().matches("[A-Za-z0-9_-]{1,80}")
                    || spec.bearerToken().length() < 32
                    || !validPublicEndpoint(spec.publicUrl())
                    || exports.putIfAbsent(spec.id(), spec) != null)
                throw new IllegalArgumentException("Invalid or duplicate A2A export");
        }
    }

    private static boolean validPublicEndpoint(String url) {
        try {
            var uri = java.net.URI.create(url);
            return "https".equals(uri.getScheme())
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getQuery() == null
                    && uri.getFragment() == null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    @GetMapping("/agent-runtimes/peers")
    public ApiResponse<List<A2aClient.View>> peers() {
        return ApiResponse.ok(client.list(UserContextHolder.currentTenantId()));
    }

    @GetMapping("/a2a/{id}/.well-known/agent-card.json")
    public ResponseEntity<?> card(@PathVariable String id) {
        var spec = exports.get(id);
        if (spec == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of(
                "name",
                spec.name(),
                "description",
                spec.name(),
                "version",
                "1.0",
                "supportedInterfaces",
                List.of(Map.of("url", spec.publicUrl(), "protocolBinding", "HTTP+JSON", "protocolVersion", "1.0")),
                "capabilities",
                Map.of(),
                "defaultInputModes",
                List.of("text/plain"),
                "defaultOutputModes",
                List.of("text/plain"),
                "securitySchemes",
                Map.of("bearer", Map.of("httpAuthSecurityScheme", Map.of("scheme", "Bearer"))),
                "securityRequirements",
                List.of(Map.of("schemes", Map.of("bearer", Map.of("list", List.of())))),
                "skills",
                List.of(Map.of("id", id, "name", spec.name(), "description", spec.name(), "tags", List.of("text")))));
    }

    @PostMapping(
            value = "/a2a/{id}/message:send",
            consumes = {"application/a2a+json", "application/json"},
            produces = {"application/a2a+json", "application/json"})
    public ResponseEntity<?> send(
            @PathVariable String id,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "A2A-Version", required = false) String protocol,
            @RequestBody JsonNode body) {
        var spec = exports.get(id);
        if (spec == null) return ResponseEntity.notFound().build();
        if (authorization == null
                || !MessageDigest.isEqual(
                        ("Bearer " + spec.bearerToken()).getBytes(StandardCharsets.UTF_8),
                        authorization.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(401)
                    .header("WWW-Authenticate", "Bearer")
                    .build();
        var message = body.path("message");
        if (!"1.0".equals(protocol)
                || !"ROLE_USER".equals(message.path("role").asText())
                || message.path("messageId").asText("").isBlank()
                || message.has("taskId")
                || message.has("contextId")
                || !message.path("parts").isArray()
                || body.path("configuration").has("pushNotificationConfig"))
            return ResponseEntity.badRequest().build();
        var query = new StringBuilder();
        for (var part : message.path("parts")) {
            if (!part.path("text").isTextual())
                return ResponseEntity.badRequest().build();
            query.append(part.path("text").asText());
        }
        if (query.isEmpty() || query.length() > 64000)
            return ResponseEntity.badRequest().build();
        var principal = CurrentUser.builder()
                .tenantId(spec.tenantId())
                .userId(spec.userId())
                .build();
        return UserContextHolder.callAs(principal, () -> invoke(spec, query.toString()));
    }

    private ResponseEntity<?> invoke(A2aProperties.Export spec, String query) {
        var agent = versions.definition(spec.tenantId(), spec.appId(), spec.versionId());
        if (!spec.tenantId().equals(agent.getTenantId())
                || !spec.appId().equals(agent.getId())
                || !agent.getApprovalRequiredTools().isEmpty()
                || !agent.getDelegateAgentIds().isEmpty()
                || !runtime.capabilities(agent.getRuntimeType()).synchronousExport())
            return ResponseEntity.status(403).build();
        var result = runtime.run(
                agent.toBuilder()
                        .toolSelectionConfigured(true)
                        .memoryEnabled(false)
                        .build(),
                AgentRequest.builder().query(query).timeoutMillis(60000L).build());
        if (!result.isCompleted()
                || result.getText() == null
                || result.getText().isBlank()) return ResponseEntity.status(502).build();
        return ResponseEntity.ok(Map.of(
                "message",
                Map.of(
                        "messageId",
                        UUID.randomUUID().toString(),
                        "role",
                        "ROLE_AGENT",
                        "parts",
                        List.of(Map.of("text", result.getText())))));
    }
}
