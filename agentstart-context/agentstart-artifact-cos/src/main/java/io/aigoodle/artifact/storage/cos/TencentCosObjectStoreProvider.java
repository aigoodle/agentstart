package io.aigoodle.artifact.storage.cos;

import io.aigoodle.artifact.ArtifactObjectStore;
import io.aigoodle.artifact.spi.ArtifactObjectStoreProvider;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

public final class TencentCosObjectStoreProvider implements ArtifactObjectStoreProvider {
    public String name() {
        return "cos";
    }

    public ArtifactObjectStore create(Environment environment) {
        var p = Binder.get(environment).bindOrCreate("spring-agent.artifacts.cos", TencentCosStorageProperties.class);
        return new TencentCosArtifactObjectStore(p);
    }
}
