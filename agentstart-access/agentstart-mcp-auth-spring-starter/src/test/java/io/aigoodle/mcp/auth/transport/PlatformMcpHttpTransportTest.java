package io.aigoodle.mcp.auth.transport;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.mcp.auth.internal.TransportContextCredentialExtractor;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.*;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.reactive.ReactorHttpHandlerAdapter;
import org.springframework.web.reactive.function.server.RouterFunctions;
import reactor.core.publisher.Mono;
import reactor.netty.http.server.HttpServer;

class PlatformMcpHttpTransportTest {
    @Test
    void nativeHttpInitializesListsCallsAndRetainsRequestCredentials() {
        var transport = PlatformMcpHttpTransport.builder()
                .jsonMapper(McpJsonDefaults.getMapper())
                .messageEndpoint("/mcp")
                .contextExtractor(request -> McpTransportContext.create(Map.of(
                        "authorization", Objects.toString(request.headers().firstHeader("Authorization"), ""))))
                .build();
        var credentials = new TransportContextCredentialExtractor(List.of("authorization"));
        var credential = new java.util.concurrent.atomic.AtomicReference<String>();
        var specification = new McpServerFeatures.AsyncToolSpecification(
                McpSchema.Tool.builder()
                        .name("echo")
                        .description("Echo with caller context")
                        .inputSchema(Map.of("type", "object", "properties", Map.of()))
                        .build(),
                (exchange, request) -> {
                    credential.set(credentials
                            .extract(new Object[] {exchange})
                            .map(value -> value.token())
                            .orElse("missing"));
                    return Mono.just(McpSchema.CallToolResult.builder()
                            .addTextContent("verified")
                            .build());
                });
        var server = McpServer.async(transport)
                .serverInfo("platform", "test")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(specification)
                .build();
        var http = HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle(new ReactorHttpHandlerAdapter(RouterFunctions.toHttpHandler(transport.getRouterFunction())))
                .bindNow();
        try {
            var clientTransport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + http.port())
                    .endpoint("/mcp")
                    .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer test-caller"))
                    .build();
            try (var client = McpClient.sync(clientTransport)
                    .requestTimeout(Duration.ofSeconds(10))
                    .build()) {
                assertEquals("platform", client.initialize().serverInfo().name());
                assertEquals("echo", client.listTools().tools().getFirst().name());
                var result = client.callTool(new McpSchema.CallToolRequest("echo", Map.of()));
                assertFalse(Boolean.TRUE.equals(result.isError()));
                assertEquals(
                        "verified", ((McpSchema.TextContent) result.content().getFirst()).text());
                assertEquals("test-caller", credential.get());
            }
        } finally {
            server.closeGracefully().block(Duration.ofSeconds(10));
            http.disposeNow();
        }
    }
}
