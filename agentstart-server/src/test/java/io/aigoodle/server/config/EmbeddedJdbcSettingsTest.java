package io.aigoodle.server.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class EmbeddedJdbcSettingsTest {
    @ParameterizedTest
    @ValueSource(strings = {"jdbc", "elasticsearch", "milvus", "pgvector"})
    void hostControlsDataSourceMigrationsAndVectorStores(String vectorStore, @TempDir Path temp) throws Exception {
        boolean mysql = new ClassPathResource("db/mysql/agentstart.yml").exists();
        assertThat(new ClassPathResource("db/postgresql/agentstart.yml").exists()).isEqualTo(!mysql);
        String dialect = mysql ? "mysql" : "postgresql";
        String url = "jdbc:" + dialect + "://localhost/host_db";
        // Inspect JDBC registration without connecting to the host.
        assertThat(DriverManager.getDriver(url).acceptsURL(url)).isTrue();

        // The imported file takes precedence over values in the same document.
        var host = Files.writeString(
                temp.resolve("host.yml"),
                """
                spring:
                  config:
                    import: classpath:db/%s/agentstart.yml
                  datasource:
                    url: %s
                    username: host_user
                  sql:
                    init:
                      mode: never
                      schema-locations: classpath:host-schema.sql
                spring-agent:
                  knowledge:
                    vector-store: %s
                  memory:
                    vector-store: pgvector
                """.formatted(dialect, url, vectorStore));
        var env = new MockEnvironment().withProperty("spring.config.location", host.toUri().toString());
        ConfigDataEnvironmentPostProcessor.applyTo(env);

        assertThat(env.getProperty("spring.datasource.url")).isEqualTo(url);
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("host_user");
        assertThat(env.getProperty("spring.datasource.password")).isNull();
        assertThat(env.getProperty("spring.datasource.driver-class-name")).isNull();
        assertThat(env.getProperty("spring.sql.init.mode")).isEqualTo("never");
        assertThat(env.getProperty("spring.sql.init.schema-locations")).isEqualTo("classpath:host-schema.sql");
        assertThat(env.getProperty("spring-agent.knowledge.vector-store")).isEqualTo(vectorStore);
        assertThat(env.getProperty("spring-agent.memory.vector-store")).isEqualTo("pgvector");
        for (String module : List.of(
                "artifacts", "evaluation", "organization", "codex", "plugins.video", "plugins.seedance", "telemetry")) {
            assertThat(env.getProperty("spring-agent." + module + ".initialize-schema"))
                    .as(module)
                    .isEqualTo("false");
        }
    }
}
