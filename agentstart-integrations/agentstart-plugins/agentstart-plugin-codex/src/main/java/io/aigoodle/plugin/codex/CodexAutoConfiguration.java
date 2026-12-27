package io.aigoodle.plugin.codex;

import io.aigoodle.artifact.ArtifactService;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(afterName = "io.aigoodle.artifact.ArtifactAutoConfiguration")
@ConditionalOnProperty(prefix = "spring-agent.codex", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(CodexProperties.class)
@EnableScheduling
public class CodexAutoConfiguration {
    @Bean
    CodexAccess codexAccess(CodexProperties properties, @Value("${spring-agent.demo.enabled:false}") boolean demo) {
        if (demo && !properties.workflows().isEmpty())
            throw new IllegalStateException("Disable the demo identity before granting Codex workflow access");
        return new CodexAccess(properties);
    }

    @Bean
    CodexFiles codexFiles(DataSource dataSource, ArtifactService artifacts, CodexAccess access) {
        return new ArtifactCodexFiles(new JdbcTemplate(dataSource), artifacts, access.maxBytes());
    }

    @Bean
    JdbcCodexJobs codexJobs(
            DataSource dataSource,
            PlatformTransactionManager transactions,
            CodexFiles files,
            CodexProperties properties,
            CodexAccess access) {
        if (properties.initializeSchema()) {
            new ResourceDatabasePopulator(new ClassPathResource("db/codex-schema.sql")).execute(dataSource);
        }
        return new JdbcCodexJobs(
                new JdbcTemplate(dataSource),
                transactions,
                files,
                Clock.systemUTC(),
                Duration.ofSeconds(properties.leaseSeconds()),
                access);
    }

    @Bean
    CodexPlugin codexPlugin(CodexJobs jobs, CodexAccess access, ArtifactService artifacts) throws IOException {
        return new CodexPlugin(jobs, access, artifacts);
    }

    @Bean
    Expiry codexExpiry(JdbcCodexJobs jobs) {
        return new Expiry(jobs);
    }

    record Expiry(JdbcCodexJobs jobs) {
        @Scheduled(fixedDelayString = "${spring-agent.codex.expiry-ms:5000}")
        public void run() {
            jobs.expire();
        }
    }
}
