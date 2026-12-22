package io.aigoodle.artifact.storage;

import io.aigoodle.artifact.ArtifactObjectStore;
import io.aigoodle.artifact.config.ArtifactStorageProperties;
import io.aigoodle.artifact.spi.ArtifactObjectStoreProvider;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.*;
import org.springframework.core.env.Environment;

/** New uploads use the configured provider; existing files use their persisted provider. */
public final class RoutingArtifactObjectStore implements ArtifactObjectStore, AutoCloseable {
    private final ArtifactStorageProperties properties;
    private final Environment environment;
    private final Map<String, ArtifactObjectStoreProvider> providers = new LinkedHashMap<>();
    private final Map<String, ArtifactObjectStore> stores = new LinkedHashMap<>();

    public RoutingArtifactObjectStore(
            ArtifactStorageProperties properties,
            Environment environment,
            List<ArtifactObjectStoreProvider> extensions) {
        this.properties = properties;
        this.environment = environment;
        ServiceLoader.load(ArtifactObjectStoreProvider.class).forEach(this::register);
        extensions.forEach(provider -> providers.put(provider.name(), provider));
        if (!providers.containsKey(properties.provider()))
            throw new IllegalArgumentException("Unknown artifact storage provider: " + properties.provider());
    }

    private void register(ArtifactObjectStoreProvider provider) {
        if (providers.putIfAbsent(provider.name(), provider) != null)
            throw new IllegalArgumentException("Duplicate artifact storage provider: " + provider.name());
    }

    private synchronized ArtifactObjectStore store(String name) {
        var factory = providers.get(name);
        if (factory == null) throw new IllegalStateException("Artifact storage provider is not installed: " + name);
        return stores.computeIfAbsent(name, ignored -> factory.create(environment));
    }

    public Stored put(String key, String mime, Path file) throws Exception {
        var stored = store(properties.provider()).put(key, mime, file);
        return new Stored(stored.bucket(), stored.key(), stored.size(), properties.provider(), stored.url());
    }

    public InputStream open(String bucket, String key, long offset, long length) throws Exception {
        return open(properties.provider(), bucket, key, offset, length);
    }

    public InputStream open(String provider, String bucket, String key, long offset, long length) throws Exception {
        return store(provider).open(bucket, key, offset, length);
    }

    public String signedUrl(String bucket, String key, String filename, boolean download) throws Exception {
        return signedUrl(properties.provider(), bucket, key, filename, download);
    }

    public String signedUrl(String provider, String bucket, String key, String filename, boolean download)
            throws Exception {
        return store(provider).signedUrl(bucket, key, filename, download);
    }

    @Override
    public String browserUrl(String bucket, String key, String filename, boolean download) throws Exception {
        return browserUrl(properties.provider(), bucket, key, filename, download);
    }

    @Override
    public String browserUrl(String provider, String bucket, String key, String filename, boolean download)
            throws Exception {
        return store(provider).browserUrl(bucket, key, filename, download);
    }

    @Override
    public String publicUrl(String provider, String bucket, String key, String mimeType) {
        return store(provider).publicUrl(bucket, key, mimeType);
    }

    public synchronized void close() throws Exception {
        Exception failure = null;
        for (var store : stores.values()) {
            if (store instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception e) {
                    if (failure == null) failure = e;
                    else failure.addSuppressed(e);
                }
            }
        }
        stores.clear();
        if (failure != null) throw failure;
    }
}
