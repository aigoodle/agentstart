package io.aigoodle.plugin.codex;

import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.plugin.codex.CodexJobs.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** API identities, device credentials and workflow grants are independent of the demo user bridge. */
public final class CodexAccess {
    private record GrantKey(String tenant, String owner, String appId) {}

    private final Map<String, Caller> clients = new HashMap<>();
    private final Map<String, Worker> devices = new HashMap<>();
    private final Map<GrantKey, Set<String>> workflows = new HashMap<>();
    private final int maxBytes;

    public CodexAccess(CodexProperties properties) {
        maxBytes = properties.maxBytes();
        var registered = new HashSet<Worker>();
        var hashes = new HashSet<String>();
        for (var device : properties.devices()) {
            var worker = new Worker(id(device.tenant()), id(device.targetId()));
            if (!registered.add(worker)) throw invalid();
            devices.put(token(hashes, device.tokenSha256()), worker);
        }
        if (registered.isEmpty()) throw invalid();
        var identities = new HashSet<List<String>>();
        for (var client : properties.clients()) {
            var caller = new Caller(
                    id(client.tenant()),
                    ownerId(client.owner()),
                    id(client.id()),
                    targets(registered, client.tenant(), client.targets()));
            if (caller.clientId().startsWith("wf:") || !identities.add(List.of(caller.tenant(), caller.clientId())))
                throw invalid();
            clients.put(token(hashes, client.tokenSha256()), caller);
        }
        for (var workflow : properties.workflows()) {
            var key = new GrantKey(id(workflow.tenant()), ownerId(workflow.owner()), id(workflow.appId()));
            if (workflows.put(key, targets(registered, key.tenant(), workflow.targets())) != null) throw invalid();
        }
        if (clients.isEmpty() && workflows.isEmpty()) throw invalid();
    }

    public int maxBytes() {
        return maxBytes;
    }

    public Caller caller(String authorization) {
        return authenticate(clients, authorization);
    }

    public Worker worker(String authorization) {
        return authenticate(devices, authorization);
    }

    Caller workflow(ConnectorExecutionContext identity) {
        String app = Objects.toString(identity.attributes().get("appId"), "");
        var key = new GrantKey(identity.tenantId(), identity.userId(), app);
        var allowed = workflows.get(key);
        if (allowed == null || blank(identity.runId()) || blank(identity.nodeId()) || blank(identity.executionId()))
            throw new Problem(403, "workflow_denied", "当前工作流未授权使用 Codex");
        // A saved task handle is valid only for the originating application and invocation.
        return new Caller(key.tenant(), key.owner(), "wf:" + hash(app + "\n" + identity.executionId()), allowed);
    }

    /** Re-check queued and active tasks against the current deployment after a configuration change. */
    boolean stillGranted(Caller owner, Origin origin, String target) {
        if (origin != null) {
            var key = new GrantKey(owner.tenant(), owner.owner(), origin.appId());
            return owner.clientId().equals("wf:" + hash(origin.appId() + "\n" + origin.executionId()))
                    && workflows.getOrDefault(key, Set.of()).contains(target);
        }
        return clients.values().stream()
                .anyMatch(c -> c.tenant().equals(owner.tenant())
                        && c.owner().equals(owner.owner())
                        && c.clientId().equals(owner.clientId())
                        && c.targets().contains(target));
    }

    private static <T> T authenticate(Map<String, T> identities, String authorization) {
        T identity = null;
        if (authorization != null
                && authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                && authorization.length() > 7
                && authorization.length() <= 4096) identity = identities.get(hash(authorization.substring(7)));
        if (identity == null) throw new Problem(401, "unauthorized", "派单或设备凭证无效");
        return identity;
    }

    private static Set<String> targets(Set<Worker> registered, String tenant, Set<String> targets) {
        if (targets == null
                || targets.isEmpty()
                || targets.stream().anyMatch(t -> !registered.contains(new Worker(tenant, t)))) throw invalid();
        return Set.copyOf(targets);
    }

    private static String token(Set<String> hashes, String hash) {
        if (hash == null || !hash.matches("[a-f0-9]{64}") || !hashes.add(hash)) throw invalid();
        return hash;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String ownerId(String value) {
        if (id(value).startsWith("codex-staging:")) throw invalid();
        return value;
    }

    private static String id(String value) {
        if (blank(value) || value.length() > 128 || value.chars().anyMatch(Character::isISOControl)) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException(
                "Check spring-agent.codex identities, unique token hashes and target grants");
    }

    static String hash(String value) {
        return hash(value.getBytes(StandardCharsets.UTF_8));
    }

    static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
