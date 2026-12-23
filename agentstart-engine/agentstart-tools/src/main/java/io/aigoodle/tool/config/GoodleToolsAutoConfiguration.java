package io.aigoodle.tool.config;

import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolProvider;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.tool.annotation.AnnotatedToolProvider;
import io.aigoodle.tool.builtin.CalculatorTool;
import io.aigoodle.tool.builtin.CurrentTimeTool;
import io.aigoodle.tool.builtin.HttpGetTool;
import io.aigoodle.tool.custom.CustomToolManager;
import io.aigoodle.tool.custom.CustomToolProperties;
import io.aigoodle.tool.execution.CurrentUserToolExecutionContextProvider;
import io.aigoodle.tool.execution.DefaultToolExecutionGateway;
import io.aigoodle.tool.execution.ToolExecutionContextProvider;
import io.aigoodle.tool.execution.ToolExecutionGateway;
import io.aigoodle.tool.execution.ToolExecutionListener;
import io.aigoodle.tool.execution.ToolExecutionPolicy;
import io.aigoodle.tool.execution.ToolExecutionProperties;
import io.aigoodle.tool.mcp.McpClientManager;
import io.aigoodle.tool.mcp.McpProperties;
import io.aigoodle.tool.mcp.McpToolProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 注册平台工具、动态提供者和统一执行网关。运行时协议由相应适配模块装配。 */
@AutoConfiguration
@EnableConfigurationProperties({ToolExecutionProperties.class, CustomToolProperties.class})
public class GoodleToolsAutoConfiguration {

    @Bean
    public static AnnotatedToolProvider annotatedToolProvider(ObjectProvider<ToolRegistry> registryProvider) {
        return new AnnotatedToolProvider(registryProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public CustomToolManager customToolManager(CustomToolProperties properties) {
        return new CustomToolManager(properties);
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public ToolExecutionGateway toolExecutionGateway(
            ToolExecutionProperties properties,
            ObjectProvider<ToolExecutionPolicy> policies,
            ObjectProvider<ToolExecutionListener> listeners,
            ObjectProvider<io.aigoodle.telemetry.api.ObservationTracer> tracers) {
        var gateway = new DefaultToolExecutionGateway(
                properties,
                policies.orderedStream().toList(),
                listeners.orderedStream().toList());
        gateway.setObservationTracer(tracers.getIfAvailable(() -> io.aigoodle.telemetry.api.ObservationTracer.NOOP));
        return gateway;
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolExecutionContextProvider toolExecutionContextProvider() {
        return new CurrentUserToolExecutionContextProvider();
    }

    @Bean
    @ConditionalOnProperty(prefix = "spring-agent.tools", name = "builtin", havingValue = "true", matchIfMissing = true)
    public CalculatorTool calculatorTool() {
        return new CalculatorTool();
    }

    @Bean
    @ConditionalOnProperty(prefix = "spring-agent.tools", name = "builtin", havingValue = "true", matchIfMissing = true)
    public CurrentTimeTool currentTimeTool() {
        return new CurrentTimeTool();
    }

    @Bean
    @ConditionalOnProperty(prefix = "spring-agent.tools", name = "builtin", havingValue = "true", matchIfMissing = true)
    public HttpGetTool httpGetTool() {
        return new HttpGetTool();
    }

    @Bean
    @ConditionalOnMissingBean
    public ToolRegistry toolRegistry(
            ObjectProvider<ToolDefinition> declaredTools,
            ObjectProvider<ToolProvider> toolProviders,
            ToolExecutionGateway executionGateway,
            ToolExecutionContextProvider contextProvider) {
        return new ToolRegistry(
                declaredTools.orderedStream().toList(),
                toolProviders.orderedStream().toList(),
                executionGateway,
                contextProvider);
    }

    /**
     * MCP client integration — exposes the tools of configured MCP servers as
     * {@link ToolProvider} tools. Active only when the MCP SDK is on the classpath.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "io.modelcontextprotocol.client.McpSyncClient")
    @EnableConfigurationProperties(McpProperties.class)
    static class McpConfiguration {

        @Bean(destroyMethod = "close")
        @ConditionalOnMissingBean
        public McpClientManager mcpClientManager(McpProperties properties) {
            return new McpClientManager(
                    properties.getServers(), properties.getConfigFile(), properties.getEncryptionSecret());
        }

        @Bean
        @ConditionalOnMissingBean(name = "mcpToolProvider")
        public McpToolProvider mcpToolProvider(McpClientManager clientManager, McpProperties properties) {
            return new McpToolProvider(clientManager, properties.getTrustedWorkflowUrls());
        }
    }
}
