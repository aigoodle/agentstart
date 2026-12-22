package io.aigoodle.artifact.storage.cos;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.artifact.spi.ArtifactObjectStoreProvider;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

class TencentCosProviderIsolationTest {
    @Test
    void discoversOnlyOwnProviderAndDoesNotPullTheOtherSdkOrBusinessModule() throws Exception {
        var providers = ServiceLoader.load(ArtifactObjectStoreProvider.class).stream()
                .map(p -> p.get())
                .toList();
        assertThat(providers).extracting(ArtifactObjectStoreProvider::name).containsExactly("cos");
        try (var store = (AutoCloseable) providers.getFirst().create(new MockEnvironment())) {
            assertThat(store).isInstanceOf(TencentCosArtifactObjectStore.class);
        }
        assertThatThrownBy(() -> Class.forName("io.minio.MinioClient")).isInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName("io.aigoodle.artifact.ArtifactService"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void bindsOwnVendorPropertiesAndDefaults() {
        var env = new MockEnvironment()
                .withProperty("spring-agent.artifacts.cos.region", "ap-shanghai")
                .withProperty("spring-agent.artifacts.cos.bucket", "images-1250000000")
                .withProperty("spring-agent.artifacts.cos.connection-timeout-ms", "20000");
        var p = Binder.get(env).bindOrCreate("spring-agent.artifacts.cos", TencentCosStorageProperties.class);
        assertThat(p.region()).isEqualTo("ap-shanghai");
        assertThat(p.bucket()).isEqualTo("images-1250000000");
        assertThat(p.connectionTimeoutMs()).isEqualTo(20000);
        assertThat(p.signedUrlExpirySeconds()).isEqualTo(300);
    }
}
