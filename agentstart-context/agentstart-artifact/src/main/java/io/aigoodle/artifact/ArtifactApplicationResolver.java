package io.aigoodle.artifact;

/** Host integration for resolving an authorized application's catalog code without coupling storage to apps. */
@FunctionalInterface
public interface ArtifactApplicationResolver {
    String resolveCode(String tenantId, String appId);
}
