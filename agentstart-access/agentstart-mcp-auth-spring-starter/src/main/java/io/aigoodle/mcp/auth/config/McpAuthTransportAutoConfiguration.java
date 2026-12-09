package io.aigoodle.mcp.auth.config;

import io.aigoodle.mcp.auth.transport.PlatformMcpHttpTransport;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.*;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.reactive.function.server.RouterFunction;

/** Native MCP server/transport binding. Authorization context survives HTTP and SDK dispatch. */
@AutoConfiguration(after = McpAuthAutoConfiguration.class)
@EnableConfigurationProperties(PlatformMcpServerProperties.class)
@org.springframework.context.annotation.Conditional(McpServerEnabledCondition.class)
public class McpAuthTransportAutoConfiguration {
    public static final String AUTHORIZATION_CONTEXT_KEY = "authorization";

    @Bean
    @ConditionalOnMissingBean
    PlatformMcpHttpTransport platformMcpHttpTransport(
            PlatformMcpServerProperties properties, org.springframework.core.env.Environment environment) {
        if (!environment.containsProperty("spring-agent.mcp.server.endpoint"))
            properties.setEndpoint(environment.getProperty(
                    "spring.ai.mcp.server.streamable-http.mcp-endpoint", properties.getEndpoint()));
        if (!environment.containsProperty("spring-agent.mcp.server.name"))
            properties.setName(environment.getProperty("spring.ai.mcp.server.name", properties.getName()));
        if (!environment.containsProperty("spring-agent.mcp.server.version"))
            properties.setVersion(environment.getProperty("spring.ai.mcp.server.version", properties.getVersion()));
        return PlatformMcpHttpTransport.builder()
                .jsonMapper(McpJsonDefaults.getMapper())
                .messageEndpoint(properties.getEndpoint())
                .keepAliveInterval(properties.getKeepAliveInterval())
                .disallowDelete(properties.isDisallowDelete())
                .contextExtractor(request -> {
                    String authorization = request.headers().firstHeader("Authorization");
                    return authorization == null || authorization.isBlank()
                            ? McpTransportContext.EMPTY
                            : McpTransportContext.create(Map.of(AUTHORIZATION_CONTEXT_KEY, authorization));
                })
                .build();
    }

    @Bean
    @ConditionalOnMissingBean(name = "platformMcpRouter")
    RouterFunction<?> platformMcpRouter(PlatformMcpHttpTransport transport) {
        return transport.getRouterFunction();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(McpAsyncServer.class)
    McpAsyncServer platformMcpServer(
            PlatformMcpHttpTransport transport,
            PlatformMcpServerProperties properties,
            ObjectProvider<McpServerFeatures.AsyncToolSpecification> tools) {
        return McpServer.async(transport)
                .serverInfo(properties.getName(), properties.getVersion())
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(tools.orderedStream().toList())
                .build();
    }
}
