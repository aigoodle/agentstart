package io.aigoodle.organization;

import static org.assertj.core.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

class OrganizationSqlTest {
    @Test
    void postgresReservations() {
        checkReservations("PostgreSQL");
    }

    @Test
    void mysqlReservations() {
        checkReservations("MySQL");
    }

    private void checkReservations(String mode) {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=" + mode + ";DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/organization-schema.sql")).execute(source);
        var db = new JdbcTemplate(source);
        // H2 reports itself as H2 in both compatibility modes.
        var sql = mode.equals("MySQL") ? new OrganizationSql(db, true) : new OrganizationSql(db);
        assertThat(sql.current("SELECT 1")).isEqualTo(mode.equals("MySQL") ? "SELECT 1 FOR SHARE" : "SELECT 1");
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
            String chat = """
                    INSERT INTO im_conversation(tenant_id,id,name,kind,owner_id,direct_key,updated_at)
                    VALUES(?,?,?,'DIRECT','creator',?,0)
                    """;
            assertThat(sql.claim(chat, "t", "1", "original", "key")).isTrue();
            assertThat(sql.claim(chat, "t", "1", "same id", "other")).isFalse();
            assertThat(sql.claim(chat, "t", "2", "same direct key", "key")).isFalse();
            assertThat(sql.claim(chat, "other", "1", "other tenant", "key")).isTrue();
            assertThat(db.queryForObject("SELECT name FROM im_conversation WHERE tenant_id='t'", String.class))
                    .isEqualTo("original");

            String cursor = "INSERT INTO org_user_cursor(tenant_id,user_id,last_seq) VALUES(?,?,?)";
            sql.ensure(cursor, "t", "u", 5);
            sql.ensure(cursor, "t", "u", 0);
            assertThat(db.queryForObject("SELECT last_seq FROM org_user_cursor", Long.class)).isEqualTo(5L);
            assertThatThrownBy(() -> sql.claim(chat, "t", "3", null, "invalid"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        });
    }
}
