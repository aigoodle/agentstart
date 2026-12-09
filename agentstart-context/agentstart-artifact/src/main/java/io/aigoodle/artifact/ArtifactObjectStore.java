package io.aigoodle.artifact;

import java.nio.file.Path;

public interface ArtifactObjectStore {
    record Stored(String bucket, String key, long size) {}

    default java.io.InputStream open(String bucket, String key, long offset, long length) throws Exception {
        throw new UnsupportedOperationException("Object streaming is not implemented");
    }

    Stored put(String key, String mimeType, Path file) throws Exception;

    String signedUrl(String bucket, String key, String filename, boolean download) throws Exception;
}
