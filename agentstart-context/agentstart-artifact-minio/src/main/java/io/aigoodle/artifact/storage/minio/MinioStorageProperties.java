package io.aigoodle.artifact.storage.minio;

import org.springframework.boot.context.properties.bind.DefaultValue;

/** Bound by the MinIO provider only. */
public record MinioStorageProperties(
        @DefaultValue("") String endpoint,
        @DefaultValue("") String accessKey,
        @DefaultValue("") String secretKey,
        @DefaultValue("agentstart-artifacts") String bucket,
        @DefaultValue("") String publicBaseUrl) {}
