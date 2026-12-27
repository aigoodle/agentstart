package io.aigoodle.server;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/**
 * Requires Docker with a local mysql:8.4 image. Run from the repository root with
 * mvn -pl agentstart-server -am -Dagentstart.db=mysql -Dagentstart.mysql.test=true
 * -Dtest=MySqlSchemaIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test
 */
@EnabledIfSystemProperty(named = "agentstart.mysql.test", matches = "true")
class MySqlSchemaIntegrationTest {

    @Test
    void schemaIsRepeatableAndEnforcesFullLengthKeys() throws Exception {
        Class.forName("com.mysql.cj.jdbc.Driver");
        String password = UUID.randomUUID().toString();
        var start = new ProcessBuilder(
                "docker", "run", "--rm", "-d", "--pull=never",
                "--tmpfs", "/var/lib/mysql:rw,size=640m", "-p", "127.0.0.1::3306",
                "-e", "MYSQL_RANDOM_ROOT_PASSWORD=yes", "-e", "MYSQL_DATABASE=agentstart_test",
                "-e", "MYSQL_USER=agentstart_test", "-e", "MYSQL_PASSWORD", "mysql:8.4");
        start.environment().put("MYSQL_PASSWORD", password);
        String container = run(start);
        try {
            String address = run(new ProcessBuilder("docker", "port", container, "3306/tcp"));
            assertTrue(address.matches("127\\.0\\.0\\.1:[0-9]+"), address);
            var dataSource = new DriverManagerDataSource(
                    "jdbc:mysql://" + address + "/agentstart_test?connectTimeout=1000&socketTimeout=10000",
                    "agentstart_test", password);
            waitForMySql(dataSource);

            var schema = new ResourceDatabasePopulator(new ClassPathResource("db/mysql/schema.sql"));
            var jdbc = new JdbcTemplate(dataSource);
            schema.execute(dataSource);
            checkScopeState(jdbc);
            checkArtifactSlots(jdbc);
            jdbc.update("""
                    INSERT INTO goodle_memories(id, tier, role, content)
                    VALUES ('1', 'test', 'test', REPEAT('🍎', 70000)), ('2', 'test', 'test', 'test')
                    """);
            schema.execute(dataSource);
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM agent_scope_state", Integer.class));
            assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM chat_artifact_ref", Integer.class));
            assertEquals(2, jdbc.queryForObject(
                    "SELECT COUNT(DISTINCT sequence_no) FROM goodle_memories WHERE metadata_json = '{}'", Integer.class));
            assertEquals(70000, jdbc.queryForObject("SELECT MAX(CHAR_LENGTH(content)) FROM goodle_memories", Integer.class));
        } finally {
            run(new ProcessBuilder("docker", "stop", "-t", "5", container));
        }
    }

    private static void checkScopeState(JdbcTemplate jdbc) {
        String insert = """
                INSERT INTO agent_scope_state(user_id, session_id, state_key, payload_json, list_value, version)
                VALUES (REPEAT('中', 512), ?, REPEAT('x', 128), '{}', FALSE, 1)
                """;
        String prefix = "💡".repeat(511);
        jdbc.update(insert, prefix + "A");
        jdbc.update(insert, prefix + "a");
        assertThrows(DuplicateKeyException.class, () -> jdbc.update(insert, prefix + "A"));
    }

    private static void checkArtifactSlots(JdbcTemplate jdbc) {
        String insert = """
                INSERT INTO chat_artifact_ref(ref_id, document_id, version_no, tenant_id, owner_id, app_id,
                        conversation_id, turn_id, slot_no, renderer, title, request_hash, created_at)
                VALUES (?, ?, 1, REPEAT('租', 128), REPEAT('户', 128), REPEAT('💡', 256), ?, ?, 1, 'text', 'demo', 'hash', 1)
                """;
        String upper = "💡".repeat(255) + "A";
        String lower = "💡".repeat(255) + "a";
        jdbc.update(insert, "ref1", "doc1", upper, upper);
        jdbc.update(insert, "ref2", "doc2", upper, lower);
        jdbc.update(insert, "ref3", "doc3", lower, upper);
        assertThrows(DuplicateKeyException.class, () -> jdbc.update(insert, "ref4", "doc4", upper, upper));
    }

    private static void waitForMySql(DriverManagerDataSource dataSource) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (true) {
            try (var connection = dataSource.getConnection()) {
                assertTrue(connection.getMetaData().getDatabaseProductVersion().startsWith("8.4."));
                return;
            } catch (SQLException startup) {
                if (System.nanoTime() >= deadline) {
                    throw startup;
                }
                Thread.sleep(250);
            }
        }
    }

    private static String run(ProcessBuilder command) throws Exception {
        var process = command.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Docker command timed out " + command.command());
        }
        assertEquals(0, process.exitValue(), command.command().toString());
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
    }
}
