package io.aigoodle.artifact.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Common selection only; each vendor owns its SDK and configuration. */
@ConfigurationProperties("spring-agent.artifacts")
public record ArtifactStorageProperties(@DefaultValue("minio") String provider) {}
