package io.aigoodle.telemetry.core;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

public final class LocalCollectorCondition implements Condition {
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String value = context.getEnvironment().getProperty("spring-agent.telemetry.endpoint");
        boolean remote = value != null && !value.isBlank();
        // Preserve the original remote-only default when upgrading existing hosts.
        return context.getEnvironment()
                .getProperty("spring-agent.telemetry.otlp.targets.local.enabled", Boolean.class, !remote);
    }
}
