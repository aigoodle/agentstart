package io.aigoodle.telemetry.core;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

public final class RemoteCollectorCondition implements Condition {
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        String value = context.getEnvironment().getProperty("spring-agent.telemetry.endpoint");
        boolean remote = value != null && !value.isBlank();
        return remote
                && context.getEnvironment()
                        .getProperty("spring-agent.telemetry.otlp.targets.agentstart.enabled", Boolean.class, true);
    }
}
