package io.aigoodle.workflow.a2a;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.builtin.AgentHandoff;
import io.aigoodle.workflow.node.builtin.AgentNodeExecutor;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;

class A2aClientTest {
    @Test
    void sendsOnlyRenderedTextAndPollsTheSameTask() throws Exception {
        var requests = new ArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var payload = new AtomicReference<String>();
        var headers = new AtomicReference<String>();
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestMethod() + " " + path);
            boolean submit = path.endsWith("message:send");
            if (submit) {
                payload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                headers.set(exchange.getRequestHeaders().getFirst("A2A-Version") + " "
                        + exchange.getRequestHeaders().getFirst("Authorization"));
            }
            var task = Map.of(
                    "id",
                    "job1",
                    "contextId",
                    "ctx",
                    "status",
                    Map.of("state", submit ? "TASK_STATE_WORKING" : "TASK_STATE_COMPLETED"),
                    "artifacts",
                    List.of(Map.of("parts", List.of(Map.of("text", "done")))));
            byte[] bytes =
                    JsonUtils.toJson(submit ? Map.of("task", task) : task).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/remote";
            var client = new A2aClient(new A2aProperties(
                    List.of(new A2aProperties.Peer("tenant", "sales", "Sales", url, "secret")), null));
            assertThrows(IllegalArgumentException.class, () -> client.send("other", "sales", "msg", "hello", 5000));
            assertTrue(client.list("other").isEmpty());
            assertFalse(JsonUtils.toJson(client.list("tenant")).contains("secret"));
            var node = NodeDef.of("remote", NodeType.AGENT)
                    .with("agentSource", "A2A")
                    .with("peerId", "sales")
                    .with("userPrompt", "{{#a.text#}}");
            var context = ExecutionContext.start(Map.of("unrelated", "PRIVATE"), null, null);
            context.setTenantId("tenant");
            context.getPool().put("a", "text", "handoff");
            var executor = new AgentNodeExecutor(null, null, new AgentHandoff(null, null, client));
            var pending = executor.execute(node, context);
            assertTrue(pending.isWaiting(), pending.getError());
            assertEquals(NodeType.SLEEP_UNTIL, pending.getWaitRequest().type());
            assertEquals("job1", context.getPool().get("remote.taskId"));
            assertTrue(executor.execute(node, context).isWaiting());
            context.getPool().put("remote", "_resume", Map.of("wokeAt", "now"));
            var result = executor.execute(node, context);
            assertFalse(result.isFailed(), result.getError());
            assertEquals("done", result.getOutputs().get("text"));
            assertEquals("ctx", result.getOutputs().get("contextId"));
            assertEquals("job1", result.getOutputs().get("taskId"));
            assertEquals("1.0 Bearer secret", headers.get());
            assertFalse(payload.get().contains("PRIVATE"));
            assertEquals(
                    "handoff",
                    JsonUtils.readTree(payload.get())
                            .at("/message/parts/0/text")
                            .asText());
            assertEquals(List.of("POST /remote/message:send", "GET /remote/tasks/job1"), requests);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void requiresHttpsForNonLocalPeers() {
        var peer = new A2aProperties.Peer("tenant", "sales", "Sales", "http://example.invalid", null);
        assertThrows(IllegalArgumentException.class, () -> new A2aClient(new A2aProperties(List.of(peer), null)));
    }
}
