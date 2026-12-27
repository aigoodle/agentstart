package io.aigoodle.telemetry.store;

import io.aigoodle.telemetry.otlp.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@ConditionalOnBean(DataSource.class)
@org.springframework.context.annotation.Conditional(io.aigoodle.telemetry.core.LocalCollectorCondition.class)
@org.springframework.boot.context.properties.EnableConfigurationProperties({
    io.aigoodle.telemetry.core.TelemetryProperties.class,
    OtlpProperties.class
})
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
    @ConditionalOnProperty(
            prefix = "spring-agent.telemetry",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    @ConditionalOnMissingBean(name = "localOtlpTarget")
    public OtlpStorageTarget localOtlpTarget(
            JdbcObservationStore store,
            OtlpProperties otlp,
            io.aigoodle.telemetry.core.TelemetryProperties properties) {
        return new OtlpStorageTarget(
                "local",
                "local",
                java.nio.file.Path.of(properties.getSpoolDirectory()).resolve("embedded"),
                otlp,
                properties,
                store,
                true,
                store::ingestOtlp);
    }
}
