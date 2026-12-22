package io.aigoodle.artifact.storage.cos;

import org.springframework.boot.context.properties.bind.DefaultValue;

/** Bound by the COS provider only. */
public record TencentCosStorageProperties(
        @DefaultValue("") String secretId,
        @DefaultValue("") String secretKey,
        @DefaultValue("ap-guangzhou") String region,
        @DefaultValue("") String bucket,
        @DefaultValue("") String publicBaseUrl,
        @DefaultValue("10000") int connectionTimeoutMs,
        @DefaultValue("180000") int socketTimeoutMs,
        @DefaultValue("128") int maxConnections,
        @DefaultValue("300") int signedUrlExpirySeconds,
        @DefaultValue("true") boolean directAccess,
        @DefaultValue("false") boolean publicReadImages) {
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public TencentCosStorageProperties {}

    public TencentCosStorageProperties(
            String secretId,
            String secretKey,
            String region,
            String bucket,
            String publicBaseUrl,
            int connectionTimeoutMs,
            int socketTimeoutMs,
            int maxConnections,
            int signedUrlExpirySeconds,
            boolean directAccess) {
        this(
                secretId,
                secretKey,
                region,
                bucket,
                publicBaseUrl,
                connectionTimeoutMs,
                socketTimeoutMs,
                maxConnections,
                signedUrlExpirySeconds,
                directAccess,
                false);
    }
}
