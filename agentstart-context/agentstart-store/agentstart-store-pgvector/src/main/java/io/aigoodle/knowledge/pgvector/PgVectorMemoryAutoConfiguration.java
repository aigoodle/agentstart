package io.aigoodle.knowledge.pgvector;

import io.aigoodle.memory.LongTermMemoryIndex;
import io.aigoodle.memory.config.GoodleMemoryAutoConfiguration;
import io.aigoodle.model.service.ModelService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@AutoConfiguration(
        afterName = {
            "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
            "io.aigoodle.model.config.GoodleModelAutoConfiguration"
        },
        before = GoodleMemoryAutoConfiguration.class)
@ConditionalOnProperty(prefix = "spring-agent.memory", name = "vector-store", havingValue = "pgvector")
@EnableConfigurationProperties(PgVectorMemoryProperties.class)
public class PgVectorMemoryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(LongTermMemoryIndex.class)
    public LongTermMemoryIndex personalMemoryIndex(
            JdbcTemplate jdbc, ModelService models, PgVectorMemoryProperties properties) {
        JdbcTemplate target = jdbc;
        if (properties.getUrl() != null && !properties.getUrl().isBlank()) {
            if (!properties.getUrl().startsWith("jdbc:postgresql:"))
                throw new IllegalArgumentException("Personal memory vector URL must use PostgreSQL");
            var datasource = new DriverManagerDataSource(
                    properties.getUrl(), properties.getUsername(), properties.getPassword());
            datasource.setDriverClassName("org.postgresql.Driver");
            target = new JdbcTemplate(datasource);
        }
        return new PgVectorMemoryIndex(target, models, properties);
    }
}
