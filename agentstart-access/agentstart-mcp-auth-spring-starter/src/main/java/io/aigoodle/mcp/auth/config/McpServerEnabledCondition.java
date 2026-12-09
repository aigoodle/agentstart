package io.aigoodle.mcp.auth.config;
/** Explicit platform settings take precedence; legacy disabled servers remain disabled. */
final class McpServerEnabledCondition extends org.springframework.boot.autoconfigure.condition.SpringBootCondition {
    public org.springframework.boot.autoconfigure.condition.ConditionOutcome getMatchOutcome(
            org.springframework.context.annotation.ConditionContext context,
            org.springframework.core.type.AnnotatedTypeMetadata metadata) {
        var env = context.getEnvironment();
        boolean enabled = env.getProperty(
                "spring-agent.mcp.server.enabled",
                Boolean.class,
                env.getProperty("spring.ai.mcp.server.enabled", Boolean.class, true));
        return new org.springframework.boot.autoconfigure.condition.ConditionOutcome(
                enabled, "Platform MCP server enabled=" + enabled);
    }
}
