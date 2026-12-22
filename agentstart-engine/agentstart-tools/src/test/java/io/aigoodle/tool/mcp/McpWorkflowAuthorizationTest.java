package io.aigoodle.tool.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.tool.execution.ToolExecutionContext;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class McpWorkflowAuthorizationTest {

    private static final String URL = "https://tools.example.test/project/mcp";
    private static final String CALLER = "Bearer caller-fixture";
    private static final ToolExecutionContext WORKFLOW =
            new ToolExecutionContext("run", "tenant", "node", null, Map.of("nodeType", "TOOL"));
    private final CurrentUser user =
            CurrentUser.builder().userId("user").tenantId("tenant").build().put("authorization", CALLER);
    private final McpSyncClient client = mock(McpSyncClient.class);
    private McpTransportContext transport;
    private McpSchema.CallToolRequest request;

    @Test
    void forwardsOnlyOnTheTrustedPostWithoutWritingTheCredentialToArgumentsOrMetadata() {
        var tool = discover("http", URL, List.of(URL));
        invoke(tool, WORKFLOW);
        assertThat(authorization("POST", URL)).isEqualTo(CALLER);
        assertThat(authorization("GET", URL)).isNull();
        assertThat(authorization("POST", URL + "/other")).isNull();
        assertThat(authorization("POST", "https://other.example.test/project/mcp")).isNull();
        assertThat(request.arguments()).containsOnlyKeys("item");
        assertThat(request.meta()).containsEntry("agentstart/runId", "run").doesNotContainValue(CALLER);
        assertThat(tool.metadata()).doesNotContainValue(CALLER);
        assertThat(WORKFLOW.metadata()).containsOnlyKeys("nodeType");

        user.put("authorization", "Bearer next-fixture");
        invoke(tool, WORKFLOW);
        assertThat(authorization("POST", URL)).isEqualTo("Bearer next-fixture");
    }

    @Test
    void matchingEditableServerIdCannotBypassDefaultDenyExactUrlOrTransportType() {
        invoke(discover("http", URL, new McpProperties().getTrustedWorkflowUrls()), WORKFLOW);
        assertThat(McpInvocationHeaders.currentAuthorization()).isNull();
        assertThat(authorization("POST", URL)).isNull();
        for (String changed : List.of(URL + "/", URL + "?alternate", URL + "#fragment", "http://other.test/mcp")) {
            invoke(discover("http", changed, List.of(URL)), WORKFLOW);
            assertThat(transport.get("authorization")).isNull();
        }
        for (String type : List.of("sse", "stdio")) {
            invoke(discover(type, URL, List.of(URL)), WORKFLOW);
            assertThat(transport.get("authorization")).isNull();
        }
    }

    @Test
    void requiresWorkflowToolAndMatchingCurrentTenant() {
        var tool = discover("http", URL, List.of(URL));
        invoke(tool, new ToolExecutionContext("run", "other", "node", null, WORKFLOW.metadata()));
        assertThat(transport.get("authorization")).isNull();
        invoke(tool, new ToolExecutionContext("run", "tenant", "node", null, Map.of("nodeType", "AGENT")));
        assertThat(transport.get("authorization")).isNull();
        invoke(tool, null);
        assertThat(transport.get("authorization")).isNull();
        UserContextHolder.callAs(null, () -> tool.execute(Map.of(), WORKFLOW));
        assertThat(transport.get("authorization")).isNull();
        user.put("authorization", " ");
        invoke(tool, WORKFLOW);
        assertThat(transport.get("authorization")).isNull();
    }

    @Test
    void existingAuthorizationWinsAndNestedScopeIsRestoredOnFailure() {
        var tool = discover("http", URL, List.of(URL));
        invoke(tool, new ToolExecutionContext("run", "tenant", "node", null,
                Map.of("nodeType", "TOOL", "authorization", "Bearer explicit")));
        assertThat(authorization("POST", URL)).isEqualTo("Bearer explicit");
        when(client.callTool(any(McpSchema.CallToolRequest.class))).thenThrow(new IllegalStateException("failure"));
        try (var ignored = McpInvocationHeaders.withAuthorization("Bearer outer")) {
            assertThatThrownBy(() -> UserContextHolder.callAs(user, () -> tool.execute(Map.of(), WORKFLOW)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(McpInvocationHeaders.currentAuthorization()).isEqualTo("Bearer outer");
        }
        assertThat(McpInvocationHeaders.currentAuthorization()).isNull();
    }

    private Object authorization(String method, String url) {
        return McpInvocationHeaders.authorizationForRequest(transport, method, URI.create(url));
    }

    private void invoke(McpToolDefinition tool, ToolExecutionContext context) {
        UserContextHolder.callAs(user, () -> tool.execute(Map.of("item", "sample"), context));
        assertThat(McpInvocationHeaders.currentAuthorization()).isNull();
    }

    private McpToolDefinition discover(String type, String url, List<String> trustedUrls) {
        var server = new McpProperties.Server();
        server.setId("editable");
        server.setType(type);
        server.setUrl(url);
        var manager = mock(McpClientManager.class);
        when(manager.servers()).thenReturn(List.of(server));
        when(manager.client(server)).thenReturn(client);
        var remote = McpSchema.Tool.builder("lookup", Map.of("type", "object")).build();
        when(client.listTools()).thenReturn(new McpSchema.ListToolsResult(List.of(remote), null, null));
        when(client.callTool(any(McpSchema.CallToolRequest.class))).thenAnswer(invocation -> {
            request = invocation.getArgument(0);
            transport = McpInvocationHeaders.transportContext();
            return new McpSchema.CallToolResult(List.of(), false, null, null);
        });
        return (McpToolDefinition) new McpToolProvider(manager, trustedUrls).getTools().getFirst();
    }
}
