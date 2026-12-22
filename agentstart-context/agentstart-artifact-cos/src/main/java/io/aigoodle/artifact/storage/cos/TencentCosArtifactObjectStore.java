package io.aigoodle.artifact.storage.cos;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.endpoint.UserSpecifiedEndpointBuilder;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.model.*;
import com.qcloud.cos.region.Region;
import io.aigoodle.artifact.ArtifactObjectStore;
import io.aigoodle.artifact.storage.ObjectUrls;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;

public final class TencentCosArtifactObjectStore implements ArtifactObjectStore, AutoCloseable {
    private final TencentCosStorageProperties properties;
    private COSClient cached;
    private COSClient cachedSigner;

    public TencentCosArtifactObjectStore(TencentCosStorageProperties properties) {
        this.properties = properties;
        if (properties.connectionTimeoutMs() <= 0
                || properties.socketTimeoutMs() <= 0
                || properties.maxConnections() <= 0
                || properties.signedUrlExpirySeconds() < 1
                || properties.signedUrlExpirySeconds() > 604800)
            throw new IllegalArgumentException("Invalid COS timeout, connection or URL expiry configuration");
        if (properties.directAccess() && !properties.publicBaseUrl().isBlank()) {
            ObjectUrls.objectUrl(properties.publicBaseUrl(), "validation");
            var uri = java.net.URI.create(properties.publicBaseUrl());
            if (uri.getRawPath() != null
                    && !uri.getRawPath().isEmpty()
                    && !uri.getRawPath().equals("/"))
                throw new IllegalArgumentException(
                        "COS direct access requires a custom origin domain without a path prefix");
        }
    }

    TencentCosArtifactObjectStore(TencentCosStorageProperties properties, COSClient client) {
        this(properties);
        this.cached = client;
    }

    private synchronized COSClient client() {
        if (cached == null) cached = createClient(false);
        return cached;
    }

    private synchronized COSClient signingClient(String bucket) {
        if (!properties.directAccess()
                || properties.publicBaseUrl().isBlank()
                || !properties.bucket().equals(bucket)) return client();
        if (cachedSigner == null) cachedSigner = createClient(true);
        return cachedSigner;
    }

    private COSClient createClient(boolean customDomain) {
        if (properties.secretId().isBlank()
                || properties.secretKey().isBlank()
                || properties.region().isBlank()
                || properties.bucket().isBlank())
            throw new IllegalStateException("Tencent COS secret-id, secret-key, region and bucket are required");
        var config = new ClientConfig(new Region(properties.region()));
        config.setHttpProtocol(HttpProtocol.https);
        config.setConnectionTimeout(properties.connectionTimeoutMs());
        config.setSocketTimeout(properties.socketTimeoutMs());
        config.setMaxConnectionsCount(properties.maxConnections());
        if (customDomain) {
            var uri = java.net.URI.create(properties.publicBaseUrl());
            config.setHttpProtocol("https".equals(uri.getScheme()) ? HttpProtocol.https : HttpProtocol.http);
            config.setEndpointBuilder(
                    new UserSpecifiedEndpointBuilder(uri.getRawAuthority(), "service.cos.myqcloud.com"));
        }
        return new COSClient(new BasicCOSCredentials(properties.secretId(), properties.secretKey()), config);
    }

    public Stored put(String key, String mimeType, Path file) throws Exception {
        String url = objectUrl(properties.bucket(), key);
        var request = new PutObjectRequest(properties.bucket(), key, file.toFile());
        var metadata = new ObjectMetadata();
        metadata.setContentType(mimeType);
        metadata.setContentLength(Files.size(file));
        request.setMetadata(metadata);
        if (properties.publicReadImages() && mimeType.startsWith("image/"))
            request.setCannedAcl(CannedAccessControlList.PublicRead);
        client().putObject(request);
        return new Stored(properties.bucket(), key, Files.size(file), "cos", url);
    }

    @Override
    public String publicUrl(String bucket, String key, String mimeType) {
        return properties.publicReadImages() && properties.bucket().equals(bucket) && mimeType.startsWith("image/")
                ? objectUrl(bucket, key)
                : null;
    }

    public String objectUrl(String bucket, String key) {
        String base = properties.publicBaseUrl().isBlank()
                ? "https://" + bucket + ".cos." + properties.region() + ".myqcloud.com"
                : properties.publicBaseUrl();
        return ObjectUrls.objectUrl(base, key);
    }

    public InputStream open(String bucket, String key, long offset, long length) {
        if (offset < 0 || length <= 0) throw new IllegalArgumentException("Invalid object range");
        var request = new GetObjectRequest(bucket, key);
        request.setRange(offset, Math.addExact(offset, length - 1));
        return client().getObject(request).getObjectContent();
    }

    public String signedUrl(String bucket, String key, String filename, boolean download) {
        var request = new GeneratePresignedUrlRequest(bucket, key, HttpMethodName.GET);
        request.setExpiration(new Date(System.currentTimeMillis() + properties.signedUrlExpirySeconds() * 1000L));
        var headers = new ResponseHeaderOverrides();
        headers.setContentDisposition(ObjectUrls.disposition(filename, download));
        request.setResponseHeaders(headers);
        return signingClient(bucket).generatePresignedUrl(request).toExternalForm();
    }

    @Override
    public String browserUrl(String bucket, String key, String filename, boolean download) {
        return properties.directAccess() ? signedUrl(bucket, key, filename, download) : null;
    }

    public synchronized void close() {
        if (cachedSigner != null) {
            cachedSigner.shutdown();
            cachedSigner = null;
        }
        if (cached != null) {
            cached.shutdown();
            cached = null;
        }
    }
}
