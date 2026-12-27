package io.aigoodle.telemetry.otlp;

import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Each opt-in destination owns its credentials, privacy settings and tenant allowlist. */
@ConfigurationProperties("spring-agent.telemetry.otlp")
public record OtlpProperties(
        @DefaultValue("agentstart") String serviceName,
        @DefaultValue("1024") int queueCapacity,
        @DefaultValue("5000") int timeoutMillis,
        String queryTarget,
        Map<String, Target> targets) {

    public OtlpProperties {
        if (serviceName == null || serviceName.isBlank())
            throw new IllegalArgumentException("service-name is required");
        if (queueCapacity < 1 || queueCapacity > 65536 || timeoutMillis < 100 || timeoutMillis > 60000)
            throw new IllegalArgumentException("OTLP requires queue-capacity 1..65536 and timeout-millis 100..60000");
        targets = targets == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(targets));
    }

    public enum Type {
        LOCAL,
        AGENTSTART,
        OTLP,
        LANGSMITH
    }

    public record Target(
            Boolean enabled,
            Type type,
            String tracesEndpoint,
            Map<String, String> headers,
            String apiKey,
            String project,
            String agentId,
            String agentEnvironment,
            Set<String> tenantIds,
            Boolean captureContent) {
        public Target {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            tenantIds = tenantIds == null ? Set.of() : Set.copyOf(tenantIds);
            if (tenantIds.stream().anyMatch(String::isBlank))
                throw new IllegalArgumentException("OTLP tenant IDs cannot be blank");
        }

        boolean accepts(String tenantId) {
            return tenantIds.isEmpty() || (tenantId != null && tenantIds.contains(tenantId));
        }

        Type kind(String name) {
            return type != null
                    ? type
                    : switch (name) {
                        case "local" -> Type.LOCAL;
                        case "agentstart" -> Type.AGENTSTART;
                        default -> Type.OTLP;
                    };
        }

        boolean capture(boolean fallback) {
            return captureContent == null ? fallback : captureContent;
        }

        @Override
        public String toString() {
            return "Target[type=" + type + ", enabled=" + enabled + "]";
        }
    }
}
