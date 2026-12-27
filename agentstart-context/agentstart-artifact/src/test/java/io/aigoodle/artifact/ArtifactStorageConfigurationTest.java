package io.aigoodle.artifact;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.artifact.config.ArtifactStorageProperties;
import io.aigoodle.artifact.spi.ArtifactObjectStoreProvider;
import io.aigoodle.artifact.storage.RoutingArtifactObjectStore;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

class ArtifactStorageConfigurationTest {
    @Configuration(proxyBeanMethods = false)
    static class Database {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(
                    "jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TestProviders {
        @Bean
        ArtifactObjectStoreProvider minioProvider() {
            return provider("minio", new ArtifactServiceTest.Store());
        }

        @Bean
        ArtifactObjectStoreProvider cosProvider() {
            return provider("cos", new ArtifactServiceTest.Store());
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ArtifactAutoConfiguration.class))
            .withUserConfiguration(Database.class);

    @Test
    void businessModuleHasNoVendorSdkOrBuiltInProvider() {
        assertThat(java.util.ServiceLoader.load(ArtifactObjectStoreProvider.class).stream())
                .isEmpty();
        assertThatThrownBy(() -> Class.forName("io.minio.MinioClient")).isInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName("com.qcloud.cos.COSClient")).isInstanceOf(ClassNotFoundException.class);
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage("Unknown artifact storage provider: minio");
        });
    }

    @Test
    void defaultsToMinioWithAnInstalledProviderAndAllowsCosSelection() {
        runner.withUserConfiguration(TestProviders.class).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ArtifactObjectStore.class)
                    .hasSingleBean(ChatArtifactService.class);
            assertThat(context.getBean(ArtifactStorageProperties.class).provider())
                    .isEqualTo("minio");
        });
        runner.withUserConfiguration(TestProviders.class)
                .withPropertyValues("spring-agent.artifacts.provider=cos")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ArtifactStorageProperties.class).provider())
                            .isEqualTo("cos");
                });
        runner.withUserConfiguration(TestProviders.class)
                .withPropertyValues("spring-agent.artifacts.provider=missing")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseMessage("Unknown artifact storage provider: missing");
                });
    }

    @Test
    void switchingUploadProviderStillReadsThePersistedProvider() throws Exception {
        var minio = org.mockito.Mockito.mock(
                ArtifactObjectStore.class,
                org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
        var cos = org.mockito.Mockito.mock(
                ArtifactObjectStore.class,
                org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
        org.mockito.Mockito.when(minio.signedUrl("old-bucket", "key", "file.png", false))
                .thenReturn("https://old.example/key");
        try (var router = new RoutingArtifactObjectStore(
                new ArtifactStorageProperties("cos"),
                new MockEnvironment(),
                List.of(provider("minio", minio), provider("cos", cos)))) {
            assertThat(router.signedUrl("minio", "old-bucket", "key", "file.png", false))
                    .isEqualTo("https://old.example/key");
            org.mockito.Mockito.verifyNoInteractions(cos);
        }
    }

    private static ArtifactObjectStoreProvider provider(String name, ArtifactObjectStore store) {
        return new ArtifactObjectStoreProvider() {
            public String name() {
                return name;
            }

            public ArtifactObjectStore create(Environment environment) {
                return store;
            }
        };
    }
}
