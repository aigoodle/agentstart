package io.aigoodle.plugin.ocr;

import static org.assertj.core.api.Assertions.*;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.aigoodle.common.crypto.AesGcmTextEncryptor;
import io.aigoodle.common.crypto.TenantSecretCodec;
import io.aigoodle.connector.ConnectorException;
import io.aigoodle.connector.connection.ConnectorConnectionService;
import io.aigoodle.connector.connection.ConnectorConnectionService.ConnectionView;
import io.aigoodle.connector.connection.ConnectorConnectionService.SaveConnectionRequest;
import io.aigoodle.connector.persistence.ConnectorConnectionMapper;
import io.aigoodle.connector.persistence.ConnectorInstallationMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class OcrConnectionTest {
    private static final String LOCAL = "http://127.0.0.1:8866/ocr";
    private static final String CLOUD = "https://example.org/ocr";
    private static final String SECRET = "private-token";
    private JdbcTemplate jdbc;
    private ConnectorConnectionService service;

    @BeforeEach
    void setup() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var schema = new ResourceDatabasePopulator(new ClassPathResource("db/connector-schema.sql"));
        schema.execute(data);
        schema.execute(data);
        jdbc = new JdbcTemplate(data);
        jdbc.update(
                """
                INSERT INTO agent_connector_installation(id,tenant_id,provider,connector_id)
                VALUES ('first','a','plugin','vision.ocr'),('second','b','plugin','vision.ocr')
                """);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        var sessions = factory.getObject();
        sessions.getConfiguration().addMapper(ConnectorConnectionMapper.class);
        sessions.getConfiguration().addMapper(ConnectorInstallationMapper.class);
        var template = new SqlSessionTemplate(sessions);
        service = new ConnectorConnectionService(
                template.getMapper(ConnectorConnectionMapper.class),
                new TenantSecretCodec(new AesGcmTextEncryptor("test")),
                template.getMapper(ConnectorInstallationMapper.class),
                List.of(new OcrConfigurationPolicy(LOCAL)));
    }

    private ConnectionView add(String tenant, String installation, String endpoint) {
        return service.save(new SaveConnectionRequest(
                null,
                tenant,
                installation,
                endpoint.equals(LOCAL) ? "自管" : "云端",
                endpoint.equals(LOCAL) ? null : Map.of("token", SECRET),
                Map.of("endpoint", endpoint)));
    }

    @Test
    void defaultSwitchIsTenantScopedAndDatabaseEnforcesUniqueness() {
        var local = add("a", "first", LOCAL);
        var cloud = add("a", "first", CLOUD);
        var other = add("b", "second", CLOUD);
        assertThat(service.list("a")).noneMatch(ConnectionView::defaultConnection);
        service.setDefault(local.id(), "a");
        service.setDefault(other.id(), "b");
        service.setDefault(cloud.id(), "a");
        assertThat(service.list("a"))
                .filteredOn(ConnectionView::defaultConnection)
                .extracting(ConnectionView::id)
                .containsExactly(cloud.id());
        assertThat(service.list("b")).singleElement().matches(ConnectionView::defaultConnection);
        assertThatThrownBy(() -> service.setDefault(cloud.id(), "b")).isInstanceOf(ConnectorException.class);
        assertThatThrownBy(() -> add("a", "second", LOCAL)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_connector_connection SET default_connection=TRUE WHERE id=?", local.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void editingNeverDisclosesOrForwardsAnOldToken() {
        var cloud = add("a", "first", CLOUD);
        assertThat(service.publicConfiguration(cloud.id(), "a")).isEqualTo(Map.of("endpoint", CLOUD));
        assertThat(service.list("a").toString()).doesNotContain(SECRET, CLOUD);
        assertThatThrownBy(() -> service.publicConfiguration(cloud.id(), "b")).isInstanceOf(ConnectorException.class);
        assertThatThrownBy(() -> service.save(new SaveConnectionRequest(
                        cloud.id(), "a", "first", "Other", null, Map.of("endpoint", "https://another.example/ocr"))))
                .isInstanceOf(IllegalArgumentException.class);
        service.save(new SaveConnectionRequest(cloud.id(), "a", "first", "Renamed", null, Map.of("endpoint", CLOUD)));
        assertThat(service.resolve(cloud.id(), "a", "first").credentials()).containsEntry("token", SECRET);
        service.save(new SaveConnectionRequest(cloud.id(), "a", "first", "Local", Map.of(), Map.of("endpoint", LOCAL)));
        assertThat(service.resolve(cloud.id(), "a", "first").credentials()).isEmpty();
        assertThat(service.test(cloud.id(), "a").success()).isTrue();
    }
}
