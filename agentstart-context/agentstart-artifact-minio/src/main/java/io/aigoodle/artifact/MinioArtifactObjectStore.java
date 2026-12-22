package io.aigoodle.artifact;

/** @deprecated Use the vendor implementation in storage.minio. */
@Deprecated
public final class MinioArtifactObjectStore extends io.aigoodle.artifact.storage.minio.MinioArtifactObjectStore {
    public MinioArtifactObjectStore(String endpoint, String accessKey, String secretKey, String bucket) {
        super(endpoint, accessKey, secretKey, bucket);
    }
}
