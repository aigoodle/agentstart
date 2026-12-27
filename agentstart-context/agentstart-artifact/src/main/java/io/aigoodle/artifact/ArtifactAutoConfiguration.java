package io.aigoodle.artifact;

import io.aigoodle.artifact.config.ArtifactStorageProperties;
import io.aigoodle.artifact.spi.ArtifactObjectStoreProvider;
import io.aigoodle.artifact.storage.RoutingArtifactObjectStore;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.*;

@AutoConfiguration(afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@EnableConfigurationProperties(ArtifactStorageProperties.class)
@EnableScheduling
@ConditionalOnBean(DataSource.class)
public class ArtifactAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ArtifactObjectStore artifactObjectStore(
            ArtifactStorageProperties properties,
            org.springframework.core.env.Environment environment,
            org.springframework.beans.factory.ObjectProvider<ArtifactObjectStoreProvider> providers) {
        return new RoutingArtifactObjectStore(
                properties, environment, providers.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    public ArtifactDownloader artifactDownloader(
            @Value("${spring-agent.artifacts.max-file-bytes:536870912}") long max) {
        return new ArtifactDownloader(max);
    }

    @Bean
    @ConditionalOnMissingBean
    public ArtifactService artifactService(
            DataSource source,
            ArtifactObjectStore objects,
            ArtifactDownloader downloader,
            org.springframework.beans.factory.ObjectProvider<ArtifactApplicationResolver> applications,
            @Value("${spring-agent.artifacts.initialize-schema:true}") boolean initialize,
            @Value("${spring-agent.artifacts.access-secret:}") String accessSecret,
            @Value("${spring-agent.web.base-path:/agent-start}") String apiBase) {
        if (initialize) new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(source);
        var service = new ArtifactService(new JdbcTemplate(source), objects, downloader);
        service.configureAccess(new ArtifactAccess(accessSecret), apiBase);
        applications.ifAvailable(service::configureApplications);
        return service;
    }

    @Bean
    @ConditionalOnMissingBean
    public DigitalHumanMaterialLibrary digitalHumanMaterialLibrary(DataSource source, ArtifactService service) {
        return new DigitalHumanMaterialLibrary(source, service);
    }

    @Bean
    @ConditionalOnMissingBean
    public ChatArtifactService chatArtifactService(DataSource source, ArtifactService service) {
        return new ChatArtifactService(source, service);
    }

    @Bean
    public Transfer artifactTransfer(ArtifactService service) {
        return new Transfer(service);
    }

    public record Transfer(ArtifactService service) {
        @Scheduled(fixedDelayString = "${spring-agent.artifacts.transfer-delay-ms:5000}")
        public void run() {
            service.transferDue();
        }
    }
}
