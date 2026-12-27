package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.core.TelemetryProperties;
import io.aigoodle.telemetry.otlp.*;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(beforeName = "io.aigoodle.telemetry.core.TelemetryAutoConfiguration")
@EnableConfigurationProperties({TelemetryProperties.class, OtlpProperties.class})
@org.springframework.context.annotation.Conditional(io.aigoodle.telemetry.core.RemoteCollectorCondition.class)
@ConditionalOnProperty(prefix = "spring-agent.telemetry", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TelemetryClientAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public RemoteObservationClient remoteObservationClient(TelemetryProperties p) {
        return new RemoteObservationClient(p.getEndpoint(), p.getApiKey(), p.getTenantApiKeys());
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(name = "remoteOtlpTarget")
    public OtlpStorageTarget remoteOtlpTarget(
            TelemetryProperties p, OtlpProperties otlp, RemoteObservationClient client) {
        return new OtlpStorageTarget(
                "agentstart", "agentstart", Path.of(p.getSpoolDirectory()), otlp, p, client, true, client::sendOtlp);
    }
}
