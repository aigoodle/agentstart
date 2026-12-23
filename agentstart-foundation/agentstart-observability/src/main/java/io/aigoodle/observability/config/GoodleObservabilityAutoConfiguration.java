package io.aigoodle.observability.config;

import io.aigoodle.observability.api.LlmMeasurementSink;
import io.aigoodle.observability.mapper.LlmCallRecordMapper;
import io.aigoodle.observability.service.LlmMetricsService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Auto-configuration for LLMOps: the metrics service plus the metering decorator that
 * the model module applies to every chat model. Disable with
 * {@code spring-agent.observability.enabled=false}.
 */
@AutoConfiguration(
        beforeName = "io.aigoodle.model.config.GoodleModelAutoConfiguration",
        after = io.aigoodle.persistence.TenantPersistenceAutoConfiguration.class)
@EnableConfigurationProperties(ObservabilityProperties.class)
@MapperScan("io.aigoodle.observability.mapper")
public class GoodleObservabilityAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "modelObservationDecorator")
    public io.aigoodle.model.runtime.ChatModelDecorator.DirectObservation modelObservationDecorator(
            org.springframework.beans.factory.ObjectProvider<LlmMetricsService> metrics,
            org.springframework.beans.factory.ObjectProvider<io.aigoodle.telemetry.api.ObservationTracer> tracers,
            ObservabilityProperties properties) {
        return (model, endpoint) -> io.aigoodle.observability.metering.ModelObservation.chat(
                model,
                endpoint,
                properties.isEnabled() ? metrics.getIfAvailable() : null,
                tracers.getIfAvailable(() -> io.aigoodle.telemetry.api.ObservationTracer.NOOP));
    }

    @Bean
    @ConditionalOnMissingBean(name = "embeddingObservationDecorator")
    public io.aigoodle.model.runtime.EmbeddingModelDecorator embeddingObservationDecorator(
            org.springframework.beans.factory.ObjectProvider<LlmMetricsService> metrics,
            org.springframework.beans.factory.ObjectProvider<io.aigoodle.telemetry.api.ObservationTracer> tracers,
            ObservabilityProperties properties) {
        return (model, endpoint) -> io.aigoodle.observability.metering.ModelObservation.embedding(
                model,
                endpoint,
                properties.isEnabled() ? metrics.getIfAvailable() : null,
                tracers.getIfAvailable(() -> io.aigoodle.telemetry.api.ObservationTracer.NOOP));
    }

    @Bean
    @ConditionalOnMissingBean(name = "imageObservationDecorator")
    public io.aigoodle.model.runtime.ImageModelDecorator imageObservationDecorator(
            org.springframework.beans.factory.ObjectProvider<LlmMetricsService> metrics,
            org.springframework.beans.factory.ObjectProvider<io.aigoodle.telemetry.api.ObservationTracer> tracers,
            ObservabilityProperties properties) {
        return (model, endpoint) -> io.aigoodle.observability.metering.ModelObservation.image(
                model,
                endpoint,
                properties.isEnabled() ? metrics.getIfAvailable() : null,
                tracers.getIfAvailable(() -> io.aigoodle.telemetry.api.ObservationTracer.NOOP));
    }

    /** 运行时仅看到计量出口。统一遵守开关，允许宿主替换写入实现。 */
    @Bean
    @ConditionalOnMissingBean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "spring-agent.observability",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    public LlmMeasurementSink llmMeasurementSink(LlmMetricsService metrics) {
        return metrics::record;
    }

    @Bean
    @ConditionalOnMissingBean
    public LlmMetricsService llmMetricsService(
            LlmCallRecordMapper callRecordMapper, ObservabilityProperties observabilityProperties) {
        return new LlmMetricsService(callRecordMapper, observabilityProperties);
    }
}
