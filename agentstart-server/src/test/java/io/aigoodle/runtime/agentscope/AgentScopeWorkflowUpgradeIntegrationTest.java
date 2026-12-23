package io.aigoodle.runtime.agentscope;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.*;
import io.aigoodle.common.context.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.runtime.ModelInstance;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.observability.api.LlmCallMeasurement;
import io.aigoodle.observability.service.LlmMetricsService;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.telemetry.api.*;
import io.aigoodle.tool.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.builtin.AgentNodeExecutor;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.io.TempDir;

/** Real native HTTP -> Harness -> gateway -> approval -> restored workflow node. No provider credentials. */
class AgentScopeWorkflowUpgradeIntegrationTest {
    @TempDir
    Path workspace;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {100, 12})
    void nativeWorkflowApprovesAndResumesWithoutRepeatingTheFirstModelCall(long tokenBudget) throws Exception {
        var requests = new ArrayList<Map<String, Object>>();
        var modelCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            requests.add(
                    JsonUtils.parseMap(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            int call = modelCalls.incrementAndGet();
            String delta = call == 1
                    ? "{\"tool_calls\":[{\"index\":0,\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":\"lookup\",\"arguments\":\"{\\\"key\\\":\\\"invoice\\\"}\"}}]}"
                    : "{\"content\":\"Verified invoice\"}";
            String body = "data: {\"id\":\"reply-" + call
                    + "\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":" + delta
                    + ",\"finish_reason\":null}]}\n\n"
                    + "data: {\"id\":\"reply-" + call + "\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\""
                    + (call == 1 ? "tool_calls" : "stop")
                    + "\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"total_tokens\":12,\"prompt_tokens_details\":{\"cached_tokens\":3}}}\n\n"
                    + "data: [DONE]\n\n";
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(body.getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        server.start();
        try {
            var calls = new AtomicInteger();
            var observedToolParents = new ArrayList<TraceContext>();
            var tool = new ToolDefinition() {
                public String name() {
                    return "lookup";
                }

                public String description() {
                    return "Look up an invoice";
                }

                public String inputSchema() {
                    return "{\"type\":\"object\",\"properties\":{\"key\":{\"type\":\"string\"}},\"required\":[\"key\"]}";
                }

                public Object execute(Map<String, Object> args) {
                    assertEquals("owner", UserContextHolder.currentUserId());
                    assertEquals("invoice", args.get("key"));
                    observedToolParents.add(ObservationContext.current());
                    calls.incrementAndGet();
                    return Map.of("verified", true);
                }
            };
            var registry = new ToolRegistry(List.of(tool), List.of());
            var models = mock(ModelService.class);
            var endpoint = ModelEndpoint.builder()
                    .tenantId("tenant-a")
                    .providerName("openai-compatible")
                    .modelName("offline-native")
                    .modelType(ModelType.LLM)
                    .apiKey("test-key")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                    .build();
            when(models.getDefaultInstance("tenant-a", ModelType.LLM))
                    .thenReturn(ModelInstance.forChat(
                            "native", endpoint, BuiltinModelProviders.custom().createChatModel(endpoint), null));
            var metrics = mock(LlmMetricsService.class);
            var measurements = new ArrayList<LlmCallMeasurement>();
            when(metrics.record(any())).thenAnswer(invocation -> {
                measurements.add(invocation.getArgument(0));
                return null;
            });
            var sdkState = new io.agentscope.core.state.InMemoryAgentStateStore();
            var factory = new DefaultAgentScopeAgentFactory(models, registry, SkillResolver.none(), sdkState);
            factory.configure(new AgentScopeModels(), metrics::record, ObservationTracer.NOOP, workspace, false, 24000);
            var store = new InMemoryAgentRunStore();
            var runtime = new AgentScopeRuntime(Map.of("default", factory), store);
            var executor = new AgentNodeExecutor(runtime);
            var node = NodeDef.of("agent", NodeType.AGENT)
                    .with("tools", List.of("lookup"))
                    .with("approvalRequiredTools", List.of("lookup"))
                    .with("maxTotalTokens", tokenBudget);
            var context = ExecutionContext.start(Map.of("query", "Verify invoice"), "conversation", null);
            context.setTenantId("tenant-a");
            context.setUserId("owner");
            context.setAppId("workflow-app");
            var principal =
                    CurrentUser.builder().tenantId("tenant-a").userId("owner").build();
            var parent = new TraceContext(UUID.randomUUID(), UUID.randomUUID(), "parent", Map.of());
            try (var trace = ObservationContext.open(parent);
                    var scope = ModelExecutionScope.open(
                            "tenant-a", "workflow-app", "conversation", context.getRunId(), "agent")) {
                var waiting = UserContextHolder.callAs(principal, () -> executor.execute(node, context));
                assertFalse(waiting.isFailed(), waiting.getError());
                assertTrue(waiting.isWaiting());
                assertEquals(0, calls.get());
                assertEquals(12, waiting.getTokenCount());
                String agentRunId = (String) waiting.getOutputs().get("agentRunId");
                var pending = (List<AgentResponse.PendingApproval>)
                        waiting.getOutputs().get("pendingApprovals");
                // Restore from a JSON checkpoint and create a fresh adapter/runtime (same persisted SDK/run stores).
                var restored = ExecutionContext.start(Map.of("query", "Verify invoice"), "conversation", null);
                restored.setTenantId("tenant-a");
                restored.setUserId("owner");
                restored.setAppId("workflow-app");
                restored.getPool()
                        .restore(JsonUtils.mapper()
                                .readValue(
                                        JsonUtils.toJson(context.getPool().snapshot()),
                                        new com.fasterxml.jackson.core.type.TypeReference<
                                                Map<String, Map<String, Object>>>() {}));
                restored.getPool()
                        .put(
                                "agent",
                                "_resume",
                                Map.of("approvalId", pending.getFirst().getApprovalId(), "decision", "APPROVE"));
                var recovered = new AgentNodeExecutor(new AgentScopeRuntime(Map.of("default", factory), store));
                var result = UserContextHolder.callAs(principal, () -> recovered.execute(node, restored));
                if (tokenBudget == 12) {
                    assertTrue(result.isFailed());
                    assertTrue(result.getError().contains("budget"), result.getError());
                    assertEquals(1, modelCalls.get());
                    assertEquals(1, measurements.size());
                    assertEquals(1, calls.get());
                    return;
                }
                assertFalse(result.isFailed(), result.getError());
                assertEquals("Verified invoice", result.getOutputs().get("text"));
                assertEquals(agentRunId, result.getOutputs().get("agentRunId"));
                assertEquals(12, result.getTokenCount());
                assertEquals(24, ((AgentUsage) result.getOutputs().get("usage")).totalTokens());
                assertEquals(1, calls.get());
                assertEquals(2, modelCalls.get());
                assertEquals(parent.traceId(), observedToolParents.getFirst().traceId());
                assertEquals(2, measurements.size());
                assertTrue(measurements.getLast().outputJson().contains("Verified invoice"));
                assertTrue(measurements.stream()
                        .allMatch(m -> "tenant-a".equals(m.tenantId())
                                && "workflow-app".equals(m.appId())
                                && agentRunId.equals(m.runId())
                                && "agent".equals(m.nodeId())));
                assertTrue(requests.get(1).toString().contains("verified"));
            }
        } finally {
            server.stop(0);
        }
    }
}
