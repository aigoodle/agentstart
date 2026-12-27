package io.aigoodle.plugin.codex;

import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("spring-agent.codex")
public record CodexProperties(
        @DefaultValue("true") boolean initializeSchema,
        @DefaultValue("16777216") int maxBytes,
        @DefaultValue("60") int leaseSeconds,
        List<Client> clients,
        List<Device> devices,
        List<WorkflowGrant> workflows) {
    public record Client(String id, String tenant, String owner, Set<String> targets, String tokenSha256) {}

    public record Device(String tenant, String targetId, String tokenSha256) {}

    public record WorkflowGrant(String tenant, String owner, String appId, Set<String> targets) {}

    public CodexProperties {
        if (maxBytes <= 0 || maxBytes > 16 * 1024 * 1024 || leaseSeconds < 5 || leaseSeconds > 3600)
            throw new IllegalArgumentException("Invalid Codex file size or lease duration");
        clients = clients == null ? List.of() : List.copyOf(clients);
        devices = devices == null ? List.of() : List.copyOf(devices);
        workflows = workflows == null ? List.of() : List.copyOf(workflows);
    }
}
