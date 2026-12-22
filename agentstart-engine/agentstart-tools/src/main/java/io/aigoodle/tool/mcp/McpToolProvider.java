package io.aigoodle.tool.mcp;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolProvider;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link ToolProvider} that surfaces the tools of every configured MCP server. The
 * tools join the {@code ToolRegistry} alongside built-in tools, so agents can call them
 * transparently. This is the MCP integration the {@code ToolProvider} SPI was designed
 * for. Tool discovery is cached after the first call; a failing server is skipped (it
 * never breaks startup).
 */
public class McpToolProvider implements ToolProvider {

    private static final Logger logger = LoggerFactory.getLogger(McpToolProvider.class);

    private final McpClientManager clientManager;
    private final List<String> trustedWorkflowUrls;
    private volatile List<ToolDefinition> discoveredTools;

    public McpToolProvider(McpClientManager clientManager) {
        this(clientManager, List.of());
    }

    public McpToolProvider(McpClientManager clientManager, List<String> trustedWorkflowUrls) {
        this.clientManager = clientManager;
        this.trustedWorkflowUrls = List.copyOf(trustedWorkflowUrls);
    }

    /** Invalidates discovery after an administrator changes the server catalog. */
    public synchronized void refresh() {
        discoveredTools = null;
    }

    @Override
    public List<ToolDefinition> getTools() {
        if (discoveredTools != null) {
            return discoveredTools;
        }
        synchronized (this) {
            if (discoveredTools == null) {
                discoveredTools = discoverTools();
            }
            return discoveredTools;
        }
    }

    private List<ToolDefinition> discoverTools() {
        List<ToolDefinition> tools = new ArrayList<>();
        for (McpProperties.Server server : clientManager.servers()) {
            if (!server.isEnabled()) continue;
            try {
                McpSyncClient client = clientManager.client(server);
                List<McpSchema.Tool> serverTools = client.listTools().tools();
                String trustedUrl = trustedWorkflowUrl(server);
                serverTools.stream()
                        .map(tool -> toAgentTool(client, server.getId(), tool, trustedUrl))
                        .forEach(tools::add);
                logger.info("MCP server '{}' contributed {} tool(s)", server.getName(), serverTools.size());
            } catch (RuntimeException discoveryFailure) {
                logger.error(
                        "Failed to load tools from MCP server '{}': {}",
                        server.getName(),
                        discoveryFailure.getMessage());
            }
        }
        return List.copyOf(tools);
    }

    private String trustedWorkflowUrl(McpProperties.Server server) {
        String url = server.getUrl();
        if (!"http".equalsIgnoreCase(server.getType()) || url == null || !trustedWorkflowUrls.contains(url)) {
            return null;
        }
        URI uri = URI.create(url);
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null
                || uri.getRawPath().isEmpty()) {
            return null;
        }
        return url;
    }

    private static ToolDefinition toAgentTool(
            McpSyncClient client, String serverId, McpSchema.Tool tool, String trustedUrl) {
        String inputSchema = tool.inputSchema() == null ? null : JsonUtils.toJson(tool.inputSchema());
        return new McpToolDefinition(client, serverId, tool.name(), tool.description(), inputSchema, trustedUrl);
    }
}
