package io.aigoodle.telemetry.store;

import io.aigoodle.telemetry.api.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@ConditionalOnBean(DataSource.class)
@org.springframework.context.annotation.Conditional(io.aigoodle.telemetry.core.LocalCollectorCondition.class)
@org.springframework.boot.context.properties.EnableConfigurationProperties(
        io.aigoodle.telemetry.core.TelemetryProperties.class)
public class TelemetryStoreAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(JdbcObservationStore.class)
    public JdbcObservationStore jdbcObservationStore(
            DataSource source, io.aigoodle.telemetry.core.TelemetryProperties properties) {
        var store = new JdbcObservationStore(new JdbcTemplate(source));
        if (properties.isInitializeSchema()) store.initialize();
        return store;
    }

    @Bean(destroyMethod = "close")
    @org.springframework.context.annotation.Primary
    @ConditionalOnBean(JdbcObservationStore.class)
    @ConditionalOnMissingBean(io.aigoodle.telemetry.client.DurableBatchExporter.class)
    public io.aigoodle.telemetry.client.DurableBatchExporter embeddedObservationExporter(
            JdbcObservationStore store, io.aigoodle.telemetry.core.TelemetryProperties properties) {
        return new io.aigoodle.telemetry.client.DurableBatchExporter(
                java.nio.file.Path.of(properties.getSpoolDirectory()).resolve("embedded"),
                store,
                properties.getBatchSize(),
                properties.getMaxSpoolBytes(),
                properties.getFlushIntervalMillis());
    }
}
