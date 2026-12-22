package io.aigoodle.artifact;

import java.nio.file.Path;

public interface ArtifactObjectStore {
    record Stored(String bucket, String key, long size, String provider, String url) {
        public Stored(String bucket, String key, long size) {
            this(bucket, key, size, "custom", null);
        }
    }

    default String publicUrl(String bucket, String key, String mimeType) {
        return null;
    }

    default String publicUrl(String provider, String bucket, String key, String mimeType) {
        return publicUrl(bucket, key, mimeType);
    }

    /** Optional signed browser link, issued only after the caller has authorized the file owner. */
    default String browserUrl(String bucket, String key, String filename, boolean download) throws Exception {
        return null;
    }

    default String browserUrl(String provider, String bucket, String key, String filename, boolean download)
            throws Exception {
        return browserUrl(bucket, key, filename, download);
    }

    default java.io.InputStream open(String provider, String bucket, String key, long offset, long length)
            throws Exception {
        return open(bucket, key, offset, length);
    }

    default String signedUrl(String provider, String bucket, String key, String filename, boolean download)
            throws Exception {
        return signedUrl(bucket, key, filename, download);
    }

    default java.io.InputStream open(String bucket, String key, long offset, long length) throws Exception {
        throw new UnsupportedOperationException("Object streaming is not implemented");
    }

    Stored put(String key, String mimeType, Path file) throws Exception;

    String signedUrl(String bucket, String key, String filename, boolean download) throws Exception;
}
