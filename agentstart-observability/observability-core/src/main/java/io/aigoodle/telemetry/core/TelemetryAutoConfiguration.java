package io.aigoodle.telemetry.core;

import io.aigoodle.telemetry.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        afterName = {
            "io.aigoodle.telemetry.store.TelemetryStoreAutoConfiguration",
            "io.aigoodle.telemetry.client.TelemetryClientAutoConfiguration"
        })
@EnableConfigurationProperties(TelemetryProperties.class)
public class TelemetryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ObservationTracer observationTracer(TelemetryProperties p, ObjectProvider<ObservationSink> sinks) {
        if (!p.isEnabled()) return ObservationTracer.NOOP;
        ObservationSink sink = sinks.getIfAvailable();
        return sink == null ? ObservationTracer.NOOP : new DefaultObservationTracer(sink);
    }
}
