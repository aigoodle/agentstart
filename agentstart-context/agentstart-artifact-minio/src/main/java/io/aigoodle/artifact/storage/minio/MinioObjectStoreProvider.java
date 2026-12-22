package io.aigoodle.artifact.storage.minio;

import io.aigoodle.artifact.ArtifactObjectStore;
import io.aigoodle.artifact.spi.ArtifactObjectStoreProvider;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

public final class MinioObjectStoreProvider implements ArtifactObjectStoreProvider {
    public String name() {
        return "minio";
    }

    public ArtifactObjectStore create(Environment environment) {
        var p = Binder.get(environment).bindOrCreate("spring-agent.artifacts.minio", MinioStorageProperties.class);
        return new MinioArtifactObjectStore(p.endpoint(), p.accessKey(), p.secretKey(), p.bucket(), p.publicBaseUrl());
    }
}
