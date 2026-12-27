package io.aigoodle.telemetry.otlp;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.TelemetryProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@AutoConfiguration(
        beforeName = "io.aigoodle.telemetry.core.TelemetryAutoConfiguration",
        afterName = {
            "io.aigoodle.telemetry.store.TelemetryStoreAutoConfiguration",
            "io.aigoodle.telemetry.client.TelemetryClientAutoConfiguration"
        })
@ConditionalOnProperty(prefix = "spring-agent.telemetry", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties({TelemetryProperties.class, OtlpProperties.class})
public class OtlpAutoConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public OtlpRunExporter otlpRunExporter(
            OtlpProperties properties, TelemetryProperties telemetry, ObjectProvider<OtlpTarget> targets) {
        return new OtlpRunExporter(
                properties, telemetry, targets.orderedStream().toList());
    }

    @Bean
    @Primary
    @ConditionalOnMissingBean(value = ObservationQueryService.class, ignored = ObservationRepository.class)
    public ObservationQueryService otlpQueries(OtlpRunExporter exporter, OtlpProperties properties) {
        return new OtlpQueries(exporter.repositories(), properties.queryTarget());
    }
}
