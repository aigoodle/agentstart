package io.aigoodle.artifact.storage.minio;

import io.aigoodle.artifact.ArtifactObjectStore;
import io.aigoodle.artifact.storage.ObjectUrls;
import io.minio.*;
import io.minio.http.Method;
import java.nio.file.*;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class MinioArtifactObjectStore implements ArtifactObjectStore, AutoCloseable {
    private final String endpoint, accessKey, secretKey, bucket, publicBaseUrl;
    private MinioClient cached;

    public MinioArtifactObjectStore(String endpoint, String accessKey, String secretKey, String bucket) {
        this(endpoint, accessKey, secretKey, bucket, "");
    }

    public MinioArtifactObjectStore(
            String endpoint, String accessKey, String secretKey, String bucket, String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
        this.endpoint = endpoint;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.bucket = bucket;
    }

    private synchronized MinioClient client() {
        if (cached != null) return cached;
        if (endpoint.isBlank() || accessKey.isBlank() || secretKey.isBlank())
            throw new IllegalStateException("MinIO is not configured");
        cached = MinioClient.builder()
                .endpoint(endpoint)
                .credentials(accessKey, secretKey)
                .httpClient(new okhttp3.OkHttpClient.Builder()
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .readTimeout(3, TimeUnit.MINUTES)
                        .writeTimeout(3, TimeUnit.MINUTES)
                        .callTimeout(5, TimeUnit.MINUTES)
                        .build())
                .build();
        return cached;
    }

    public synchronized void close() throws Exception {
        if (cached != null) cached.close();
    }

    public Stored put(String key, String mime, Path file) throws Exception {
        var client = client();
        // Provision a private bucket in deployment; never grant public read to generated files.
        client.uploadObject(UploadObjectArgs.builder()
                .bucket(bucket)
                .object(key)
                .filename(file.toString())
                .contentType(mime)
                .build());
        return new Stored(
                bucket,
                key,
                Files.size(file),
                "minio",
                ObjectUrls.objectUrl(
                        publicBaseUrl.isBlank() ? endpoint.replaceAll("/+$", "") + "/" + bucket : publicBaseUrl, key));
    }

    @Override
    public java.io.InputStream open(String bucket, String key, long offset, long length) throws Exception {
        return client().getObject(GetObjectArgs.builder()
                .bucket(bucket)
                .object(key)
                .offset(offset)
                .length(length)
                .build());
    }

    public String signedUrl(String bucket, String key, String filename, boolean download) throws Exception {
        String safe = filename.replaceAll("[^a-zA-Z0-9._-]", "_");
        String disposition = (download ? "attachment" : "inline") + "; filename=\"" + safe + "\"; filename*=UTF-8''"
                + java.net.URLEncoder.encode(filename, java.nio.charset.StandardCharsets.UTF_8)
                        .replace("+", "%20");
        return client().getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                .method(Method.GET)
                .bucket(bucket)
                .object(key)
                .expiry(5, TimeUnit.MINUTES)
                .extraQueryParams(Map.of("response-content-disposition", disposition))
                .build());
    }
}
