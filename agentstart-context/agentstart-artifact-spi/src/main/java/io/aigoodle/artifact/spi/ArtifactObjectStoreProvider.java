package io.aigoodle.artifact.spi;

import io.aigoodle.artifact.ArtifactObjectStore;
import org.springframework.core.env.Environment;

/** Register via META-INF/services or as a Spring bean to add an object storage vendor. */
public interface ArtifactObjectStoreProvider {
    String name();

    ArtifactObjectStore create(Environment environment);
}
