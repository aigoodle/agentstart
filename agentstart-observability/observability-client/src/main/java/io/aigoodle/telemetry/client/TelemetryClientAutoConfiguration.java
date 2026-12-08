package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.TelemetryProperties;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.aigoodle.telemetry.core.TelemetryAutoConfiguration")
@EnableConfigurationProperties(TelemetryProperties.class)
@org.springframework.context.annotation.Conditional(io.aigoodle.telemetry.core.RemoteCollectorCondition.class)
@ConditionalOnProperty(prefix = "spring-agent.telemetry", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TelemetryClientAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public RemoteObservationClient remoteObservationClient(TelemetryProperties p) {
        return new RemoteObservationClient(p.getEndpoint(), p.getApiKey(), p.getTenantApiKeys());
    }

    @Bean(destroyMethod = "close")
    @org.springframework.context.annotation.Primary
    @ConditionalOnMissingBean(DurableBatchExporter.class)
    public DurableBatchExporter durableObservationExporter(TelemetryProperties p, RemoteObservationClient client) {
        if (p.getEndpoint() == null || p.getEndpoint().isBlank())
            throw new IllegalArgumentException("telemetry.endpoint must not be blank when configured");
        return new DurableBatchExporter(
                Path.of(p.getSpoolDirectory()),
                client,
                p.getBatchSize(),
                p.getMaxSpoolBytes(),
                p.getFlushIntervalMillis());
    }
}
