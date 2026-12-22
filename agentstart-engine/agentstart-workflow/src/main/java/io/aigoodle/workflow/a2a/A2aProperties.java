package io.aigoodle.workflow.a2a;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Operator-managed targets. Graph JSON never supplies a URL, authorization header or tenant. */
@ConfigurationProperties("spring-agent.a2a")
public record A2aProperties(List<Peer> peers, List<Export> exports) {
    public A2aProperties {
        peers = peers == null ? List.of() : List.copyOf(peers);
        exports = exports == null ? List.of() : List.copyOf(exports);
    }

    public record Peer(String tenantId, String id, String name, String baseUrl, String bearerToken) {
        @Override
        public String toString() {
            return "Peer[" + tenantId + "/" + id + "]";
        }
    }

    public record Export(
            String tenantId,
            String id,
            String name,
            String appId,
            String versionId,
            String publicUrl,
            String userId,
            String bearerToken) {
        @Override
        public String toString() {
            return "Export[" + tenantId + "/" + id + "]";
        }
    }
}
