package io.aigoodle.artifact.storage.minio;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.artifact.spi.ArtifactObjectStoreProvider;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

class MinioProviderIsolationTest {
    @Test
    void discoversOnlyOwnProviderAndDoesNotPullTheOtherSdkOrBusinessModule() throws Exception {
        var providers = ServiceLoader.load(ArtifactObjectStoreProvider.class).stream()
                .map(p -> p.get())
                .toList();
        assertThat(providers).extracting(ArtifactObjectStoreProvider::name).containsExactly("minio");
        try (var store = (AutoCloseable) providers.getFirst().create(new MockEnvironment())) {
            assertThat(store).isInstanceOf(MinioArtifactObjectStore.class);
        }
        assertThatThrownBy(() -> Class.forName("com.qcloud.cos.COSClient")).isInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName("io.aigoodle.artifact.ArtifactService"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void bindsOwnVendorPropertiesAndDefaults() {
        var env = new MockEnvironment()
                .withProperty("spring-agent.artifacts.minio.endpoint", "https://minio.example")
                .withProperty("spring-agent.artifacts.minio.bucket", "images");
        var p = Binder.get(env).bindOrCreate("spring-agent.artifacts.minio", MinioStorageProperties.class);
        assertThat(p.endpoint()).isEqualTo("https://minio.example");
        assertThat(p.bucket()).isEqualTo("images");
        assertThat(p.publicBaseUrl()).isEmpty();
    }
}
