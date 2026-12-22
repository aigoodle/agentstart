package io.aigoodle.observability.config;

import io.aigoodle.model.config.GoodleModelAutoConfiguration;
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
        before = GoodleModelAutoConfiguration.class,
        after = io.aigoodle.persistence.TenantPersistenceAutoConfiguration.class)
@EnableConfigurationProperties(ObservabilityProperties.class)
@MapperScan("io.aigoodle.observability.mapper")
public class GoodleObservabilityAutoConfiguration {
    public GoodleObservabilityAutoConfiguration() {
        var registry = io.micrometer.context.ContextRegistry.getInstance();
        registry.registerThreadLocalAccessor(
                io.aigoodle.common.context.UserContextHolder.CONTEXT_KEY,
                io.aigoodle.common.context.UserContextHolder::get,
                io.aigoodle.common.context.UserContextHolder::set,
                io.aigoodle.common.context.UserContextHolder::clear);
        registry.registerThreadLocalAccessor(
                io.aigoodle.common.context.ModelExecutionScope.CONTEXT_KEY,
                io.aigoodle.common.context.ModelExecutionScope::current,
                io.aigoodle.common.context.ModelExecutionScope::setCurrent,
                () -> io.aigoodle.common.context.ModelExecutionScope.setCurrent(null));
        registry.registerThreadLocalAccessor(
                io.aigoodle.telemetry.api.ObservationContext.CONTEXT_KEY,
                io.aigoodle.telemetry.api.ObservationContext::current,
                io.aigoodle.telemetry.api.ObservationContext::setCurrent,
                () -> io.aigoodle.telemetry.api.ObservationContext.setCurrent(null));
        reactor.core.publisher.Hooks.enableAutomaticContextPropagation();
    }

    @Bean
    @ConditionalOnMissingBean(name = "modelObservationDecorator")
    public io.aigoodle.model.runtime.ChatModelDecorator modelObservationDecorator(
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

    @Bean
    @ConditionalOnMissingBean
    public LlmMetricsService llmMetricsService(
            LlmCallRecordMapper callRecordMapper, ObservabilityProperties observabilityProperties) {
        return new LlmMetricsService(callRecordMapper, observabilityProperties);
    }
}
