package io.aigoodle.knowledge.reader;

/** Optional host bridge. Credentials and endpoint selection belong to the plugin runtime. */
@FunctionalInterface
public interface DocumentOcr {
    String recognize(String tenantId, String userId, String executionId, byte[] image, String mimeType);
}
