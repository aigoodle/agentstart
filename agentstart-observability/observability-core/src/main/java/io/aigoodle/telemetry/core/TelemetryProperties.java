package io.aigoodle.telemetry.core;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("spring-agent.telemetry")
public class TelemetryProperties {
    private java.util.Map<String, String> tenantApiKeys = new java.util.LinkedHashMap<>();

    public java.util.Map<String, String> getTenantApiKeys() {
        return tenantApiKeys;
    }

    public void setTenantApiKeys(java.util.Map<String, String> v) {
        tenantApiKeys = v;
    }

    private boolean initializeSchema = true;

    public boolean isInitializeSchema() {
        return initializeSchema;
    }

    public void setInitializeSchema(boolean value) {
        initializeSchema = value;
    }

    private boolean enabled = true;
    private String endpoint = "";
    private String apiKey = "";
    private String spoolDirectory = "data/telemetry-spool";
    private int batchSize = 100;
    private long maxSpoolBytes = 268435456;
    private long flushIntervalMillis = 500;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String v) {
        endpoint = v;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String v) {
        apiKey = v;
    }

    public String getSpoolDirectory() {
        return spoolDirectory;
    }

    public void setSpoolDirectory(String v) {
        spoolDirectory = v;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int v) {
        if (v < 1 || v > 1000) throw new IllegalArgumentException("batch-size must be 1..1000");
        batchSize = v;
    }

    public long getMaxSpoolBytes() {
        return maxSpoolBytes;
    }

    public void setMaxSpoolBytes(long v) {
        if (v < 1) throw new IllegalArgumentException("max-spool-bytes must be positive");
        maxSpoolBytes = v;
    }

    public long getFlushIntervalMillis() {
        return flushIntervalMillis;
    }

    public void setFlushIntervalMillis(long v) {
        if (v < 50) throw new IllegalArgumentException("flush interval must be >=50ms");
        flushIntervalMillis = v;
    }
}
