package io.aigoodle.tool.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import java.net.URI;
import java.util.Map;

/** Per-invocation HTTP headers propagated to an MCP transport without shared user state. */
public final class McpInvocationHeaders {
    static final String AUTHORIZATION = "authorization";
    private static final String WORKFLOW_URL = "workflowUrl";
    private static final ThreadLocal<McpTransportContext> HEADERS = new ThreadLocal<>();

    private McpInvocationHeaders() {}

    public static Scope withAuthorization(Object authorization) {
        return withAuthorization(authorization, null);
    }

    static Scope withAuthorization(Object authorization, String workflowUrl) {
        McpTransportContext previous = HEADERS.get();
        String value = authorization == null ? null : authorization.toString().trim();
        if (value == null || value.isEmpty()) HEADERS.remove();
        else HEADERS.set(McpTransportContext.create(workflowUrl == null
                ? Map.of(AUTHORIZATION, value)
                : Map.of(AUTHORIZATION, value, WORKFLOW_URL, workflowUrl)));
        return () -> {
            if (previous == null) HEADERS.remove();
            else HEADERS.set(previous);
        };
    }

    public static String currentAuthorization() {
        return (String) transportContext().get(AUTHORIZATION);
    }

    static McpTransportContext transportContext() {
        McpTransportContext current = HEADERS.get();
        return current == null ? McpTransportContext.EMPTY : current;
    }

    // A cached client is keyed by editable server ID. Recheck the actual transport URI before sending a credential.
    static Object authorizationForRequest(McpTransportContext context, String method, URI requestUri) {
        Object expected = context.get(WORKFLOW_URL);
        if (expected != null && (!"POST".equals(method) || !expected.equals(requestUri.toString()))) {
            return null;
        }
        return context.get(AUTHORIZATION);
    }

    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
