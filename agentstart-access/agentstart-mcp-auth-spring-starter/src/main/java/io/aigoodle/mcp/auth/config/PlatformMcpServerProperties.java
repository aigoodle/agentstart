package io.aigoodle.mcp.auth.config;

@lombok.Data
@org.springframework.boot.context.properties.ConfigurationProperties("spring-agent.mcp.server")
public class PlatformMcpServerProperties {
    private boolean enabled = true;
    private String endpoint = "/mcp";
    private String name = "agentstart";
    private String version = "0.2.0";
    private java.time.Duration keepAliveInterval = java.time.Duration.ofMinutes(30);
    private boolean disallowDelete;
}
