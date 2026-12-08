package io.aigoodle.telemetry.server;

import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("observability.collector")
public class CollectorProperties {
    private String apiKey = "";
    private String tenantId = "default";
    private Map<String, String> keys = new LinkedHashMap<>();

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String v) {
        apiKey = v;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String v) {
        tenantId = v;
    }

    public Map<String, String> getKeys() {
        return keys;
    }

    public void setKeys(Map<String, String> v) {
        keys = v;
    }

    public String authenticate(String supplied) {
        if (supplied == null || supplied.isBlank()) return null;
        for (var entry : keys.entrySet()) if (equal(entry.getKey(), supplied)) return entry.getValue();
        return apiKey != null && !apiKey.isBlank() && equal(apiKey, supplied) ? tenantId : null;
    }

    private static boolean equal(String a, String b) {
        return java.security.MessageDigest.isEqual(
                a.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
