package io.aigoodle.artifact;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.*;

@AutoConfiguration(afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@EnableScheduling
@ConditionalOnBean(DataSource.class)
public class ArtifactAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ArtifactObjectStore artifactObjectStore(
            @Value("${spring-agent.artifacts.minio.endpoint:}") String endpoint,
            @Value("${spring-agent.artifacts.minio.access-key:}") String access,
            @Value("${spring-agent.artifacts.minio.secret-key:}") String secret,
            @Value("${spring-agent.artifacts.minio.bucket:agentstart-artifacts}") String bucket) {
        return new MinioArtifactObjectStore(endpoint, access, secret, bucket);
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
            @Value("${spring-agent.artifacts.initialize-schema:true}") boolean initialize,
            @Value("${spring-agent.artifacts.access-secret:}") String accessSecret,
            @Value("${spring-agent.web.base-path:/agent-start}") String apiBase) {
        if (initialize) new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(source);
        var service = new ArtifactService(new JdbcTemplate(source), objects, downloader);
        service.configureAccess(new ArtifactAccess(accessSecret), apiBase);
        return service;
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
