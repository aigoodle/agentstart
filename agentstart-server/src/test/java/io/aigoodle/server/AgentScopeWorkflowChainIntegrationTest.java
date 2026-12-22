package io.aigoodle.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.context.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.runtime.ModelInstance;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.tool.*;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.service.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:agentscopechain;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.channel.backfill-enabled=false",
            "management.health.redis.enabled=false",
            "spring-agent.agentscope.memory.enabled=false",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/agentscope-chain-${random.uuid}",
            "spring-agent.agentscope.workspace=${java.io.tmpdir}/agentstart-upgrade-chain-test"
        })
class AgentScopeWorkflowChainIntegrationTest {
    @Autowired
    PersistentWorkflowRunner runner;

    @Autowired
    HumanInteractionService interactions;

    @Autowired
    ToolRegistry tools;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ModelService models;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    io.aigoodle.connector.execution.ConnectorExecutionGateway connectors;

    @Test
    void imageGenerationWaitsForManagedFileWithoutHumanInputOrSdkInboxTools() {
        String name = "connector__plugin__media_image__generate";
        String imagePath = "/agent-start/artifacts/" + "b".repeat(64) + "/content";
        String renderedImage = "<agent-image src=\"" + imagePath + "\" alt=\"猫咪\"></agent-image>";
        var modelCalls = new AtomicInteger();
        io.agentscope.core.model.Model model = new io.agentscope.core.model.Model() {
            public String getModelName() {
                return "image-offline";
            }

            public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> schemas,
                    io.agentscope.core.model.GenerateOptions options) {
                assertNotNull(options);
                assertEquals(false, options.getAdditionalBodyParams().get("enable_thinking"));
                assertTrue(schemas.stream().noneMatch(tool -> tool.getName().equals("wait_async_results")));
                if (modelCalls.incrementAndGet() == 1) {
                    var descriptor = JsonUtils.toJson(schemas);
                    assertTrue(descriptor.contains("soft lighting"));
                    assertTrue(descriptor.contains("Explicit generated arguments take precedence"));
                    return reactor.core.publisher.Flux.just(NativeAgentTestModels.response(NativeAgentTestModels.tool(
                            "image-call", name, "{\"prompt\":\"beach portrait, soft lighting\",\"size\":\"4K\"}")));
                }
                assertTrue(JsonUtils.toJson(messages).contains(imagePath));
                assertTrue(JsonUtils.toJson(messages).contains("presentation"));
                assertTrue(JsonUtils.toJson(messages).contains("先展示图片"));
                assertTrue(JsonUtils.toJson(messages).contains("<agent-image"));
                assertTrue(JsonUtils.toJson(messages).contains("</agent-image>"));
                assertTrue(JsonUtils.toJson(messages).contains("presentation.html"));
                assertFalse(JsonUtils.toJson(messages).contains("STORING"));
                return reactor.core.publisher.Flux.just(
                        NativeAgentTestModels.response(NativeAgentTestModels.text(renderedImage)));
            }
        };
        when(models.getDefaultInstance("default", ModelType.LLM))
                .thenReturn(NativeAgentTestModels.instance(
                        "offline",
                        ModelEndpoint.builder()
                                .modelName("offline")
                                .providerName("qwen")
                                .modelType(ModelType.LLM)
                                .build(),
                        model));
        var queries = new AtomicInteger();
        when(connectors.execute(any())).thenAnswer(invocation -> {
            var request = invocation.getArgument(0, io.aigoodle.connector.execution.ConnectorExecutionRequest.class);
            assertEquals("beach portrait, soft lighting", request.arguments().get("prompt"));
            assertEquals("4K", request.arguments().get("size"));
            assertFalse(request.arguments().containsKey("resultPresentation"));
            assertEquals(Map.of("modelId", "image"), request.arguments().get("model"));
            if (queries.incrementAndGet() == 1) {
                assertNull(request.context().attributes().get("pluginTaskOperation"));
                return new io.aigoodle.connector.execution.ConnectorResult(
                        true,
                        null,
                        List.of(),
                        null,
                        Map.of(
                                "pluginTask",
                                Map.of(
                                        "pluginVersion",
                                        "1.0.0",
                                        "artifactTransfer",
                                        true,
                                        "task",
                                        Map.of(
                                                "id",
                                                "file",
                                                "nextPollAt",
                                                "2000-01-01T00:00:00Z",
                                                "state",
                                                Map.of("status", "STORING")))));
            }
            assertEquals("QUERY", request.context().attributes().get("pluginTaskOperation"));
            return io.aigoodle.connector.execution.ConnectorResult.success(Map.of(
                    "imageUrl",
                    imagePath,
                    "files",
                    List.of(Map.of("artifactId", "b".repeat(64), "kind", "image", "status", "READY"))));
        });
        assertTrue(tools.has(name));
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("agent", NodeType.AGENT)
                .with("runtimeType", "AGENTSCOPE")
                .with("runtimeRef", "")
                .with("model", Map.of("completionParams", Map.of("enable_thinking", false)))
                .with("memoryEnabled", false)
                .with(
                        "tools",
                        List.of(Map.of(
                                "name",
                                name,
                                "resultPresentation",
                                Map.of("format", "IMAGE_PREVIEW", "instructions", "先展示图片"),
                                "presetParameters",
                                Map.of(
                                        "model",
                                        Map.of("modelId", "image"),
                                        "prompt",
                                        "soft lighting",
                                        "size",
                                        "2K")))));
        graph.addNode(NodeDef.of("end", NodeType.END)
                .with(
                        "outputs",
                        Map.of(
                                "answer",
                                "{{#agent.text#}}",
                                "fileUrl",
                                "{{#agent.file.url#}}",
                                "firstId",
                                "{{#agent.files[0].artifactId#}}")));
        graph.addEdge(EdgeDef.of("start", "agent"));
        graph.addEdge(EdgeDef.of("agent", "end"));
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId("default").userId("image-owner").build(), () -> {
                    var result = runner.start(
                            "default",
                            "image-flow",
                            "v1",
                            graph,
                            Map.of("query", "Generate a beach portrait"),
                            "image-conversation",
                            WorkflowRunOptions.defaults().withAppId("image-app"));
                    assertEquals(WorkflowRunStatus.SUCCEEDED, result.getStatus(), result.getError());
                    assertNull(result.getWaitRequest());
                    assertEquals(renderedImage, result.getOutputs().get("answer"));
                    assertEquals(imagePath, result.getOutputs().get("fileUrl"));
                    assertEquals("b".repeat(64), result.getOutputs().get("firstId"));
                });
        assertEquals(2, queries.get());
        assertEquals(2, modelCalls.get());
    }

    @Test
    void startAgentTwoHumanApprovalsAndEndPersistUsageAndKeepOneAgentRun() throws Exception {
        var modelCalls = new AtomicInteger();
        var businessCalls = new AtomicInteger();
        var requests = Collections.synchronizedList(new ArrayList<Map<String, Object>>());
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            requests.add(
                    JsonUtils.parseMap(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            int call = modelCalls.incrementAndGet();
            String delta = call <= 2
                    ? "{\"tool_calls\":[{\"index\":0,\"id\":\"call-" + call
                            + "\",\"type\":\"function\",\"function\":{\"name\":\"upgrade_lookup\",\"arguments\":\"{}\"}}]}"
                    : "{\"content\":\"Workflow verified\"}";
            String body = "data: {\"id\":\"reply-" + call + "\",\"choices\":[{\"index\":0,\"delta\":"
                    + delta + ",\"finish_reason\":null}]}\n\n"
                    + "data: {\"id\":\"reply-" + call + "\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\""
                    + (call <= 2 ? "tool_calls" : "stop")
                    + "\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"total_tokens\":12}}\n\n"
                    + "data: [DONE]\n\n";
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(body.getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        server.start();
        try {
            var endpoint = ModelEndpoint.builder()
                    .tenantId("default")
                    .modelName("native-chain")
                    .providerName("openai-compatible")
                    .modelType(ModelType.LLM)
                    .apiKey("offline-key")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                    .build();
            when(models.getDefaultInstance("default", ModelType.LLM))
                    .thenReturn(ModelInstance.forChat(
                            "chain",
                            endpoint,
                            io.aigoodle.model.provider.builtin.BuiltinModelProviders.custom()
                                    .createChatModel(endpoint),
                            null));
            tools.register(new ToolDefinition() {
                public String name() {
                    return "upgrade_lookup";
                }

                public String description() {
                    return "Lookup a business record";
                }

                public String inputSchema() {
                    return "{\"type\":\"object\",\"properties\":{\"model\":{\"type\":\"object\"},\"enabled\":{\"type\":\"boolean\"},\"count\":{\"type\":\"integer\"}},\"required\":[\"model\",\"enabled\",\"count\"],\"additionalProperties\":false}";
                }

                public Object execute(Map<String, Object> input) {
                    assertEquals(Map.of("modelId", "fixed-image"), input.get("model"));
                    assertEquals(false, input.get("enabled"));
                    assertEquals(2, input.get("count"));
                    businessCalls.incrementAndGet();
                    return "verified";
                }
            });
            var graph = new WorkflowGraph();
            graph.addNode(NodeDef.of("start", NodeType.START));
            graph.addNode(NodeDef.of("agent", NodeType.AGENT)
                    .with("runtimeType", "AGENTSCOPE")
                    .with("runtimeRef", "")
                    .with(
                            "tools",
                            List.of(Map.of(
                                    "name",
                                    "upgrade_lookup",
                                    "presetParameters",
                                    Map.of(
                                            "model",
                                            Map.of("modelId", "fixed-image"),
                                            "enabled",
                                            false,
                                            "count",
                                            "{{#sys.count#}}"))))
                    .with("approvalRequiredTools", List.of("upgrade_lookup")));
            graph.addNode(NodeDef.of("end", NodeType.END).with("outputs", Map.of("answer", "{{#agent.text#}}")));
            graph.addEdge(EdgeDef.of("start", "agent"));
            graph.addEdge(EdgeDef.of("agent", "end"));
            var caller = CurrentUser.builder()
                    .tenantId("default")
                    .userId("chain-owner")
                    .build();
            UserContextHolder.runAs(caller, () -> {
                var waiting = runner.start(
                        "default",
                        "upgrade-flow",
                        "v1",
                        graph,
                        Map.of("query", "Verify records", "count", 2),
                        "upgrade-conversation",
                        WorkflowRunOptions.defaults().withAppId("upgrade-app"));
                assertEquals(WorkflowRunStatus.WAITING, waiting.getStatus(), waiting.getError());
                assertEquals(0, businessCalls.get());
                String workflowRun = waiting.getRunId();
                String traceId = waiting.getTraceId();
                assertNotNull(traceId);
                String agentRun =
                        String.valueOf(waiting.getWaitRequest().inputSchema().get("x-agent-run-id"));
                String interactionId = null;
                for (int round = 0; round < 2; round++) {
                    var schema = waiting.getWaitRequest().inputSchema();
                    var properties = (Map<?, ?>) schema.get("properties");
                    String approvalId = properties.keySet().iterator().next().toString();
                    String token = schema.get("x-access-token").toString();
                    var submission = interactions.submitPublic(token, Map.of(approvalId, "APPROVE"), "Approved");
                    assertTrue(submission.accepted());
                    if (interactionId == null)
                        interactionId =
                                submission.interaction().get("interactionId").toString();
                    else assertEquals(interactionId, submission.interaction().get("interactionId"));
                    waiting = (WorkflowRunResult) submission.runResult();
                    if (round == 0) {
                        assertEquals(WorkflowRunStatus.WAITING, waiting.getStatus(), waiting.getError());
                        assertEquals("pending", submission.interaction().get("status"));
                        assertEquals(
                                agentRun, waiting.getWaitRequest().inputSchema().get("x-agent-run-id"));
                        assertEquals(1, businessCalls.get());
                        assertThrows(
                                io.aigoodle.common.exception.PlatformException.class,
                                () -> interactions.submitPublic(
                                        token, Map.of(approvalId, "APPROVE"), "Stale approval"));
                    }
                }
                assertEquals(WorkflowRunStatus.SUCCEEDED, waiting.getStatus(), waiting.getError());
                assertEquals("Workflow verified", waiting.getOutputs().get("answer"));
                assertEquals(traceId, waiting.getTraceId(), "Resume must preserve the original workflow trace");
                assertEquals(2, businessCalls.get());
                assertEquals(3, modelCalls.get());
                assertEquals(
                        36L,
                        jdbc.queryForObject(
                                "SELECT SUM(total_tokens) FROM goodle_llm_calls WHERE run_id=?", Long.class, agentRun));
                assertEquals(
                        1L, jdbc.queryForObject("SELECT COUNT(*) FROM goodle_runs WHERE id=?", Long.class, agentRun));
                assertEquals(
                        "SUCCEEDED",
                        jdbc.queryForObject(
                                "SELECT status FROM goodle_workflow_checkpoints WHERE run_id=?",
                                String.class,
                                workflowRun));
                assertTrue(requests.get(2).toString().contains("verified"));
                modelCalls.set(0);
                var cancelledWait = runner.start(
                        "default",
                        "upgrade-flow",
                        "v1",
                        graph,
                        Map.of("query", "Cancel this approval", "count", 2),
                        "cancel-conversation",
                        WorkflowRunOptions.defaults().withAppId("upgrade-app"));
                assertEquals(WorkflowRunStatus.WAITING, cancelledWait.getStatus(), cancelledWait.getError());
                String cancelledAgent = cancelledWait
                        .getWaitRequest()
                        .inputSchema()
                        .get("x-agent-run-id")
                        .toString();
                assertTrue(runner.cancel("default", cancelledWait.getRunId(), "Cancelled by test"));
                assertEquals(
                        "CANCELLED",
                        jdbc.queryForObject("SELECT status FROM goodle_runs WHERE id=?", String.class, cancelledAgent));
                assertEquals(
                        "CANCELLED",
                        jdbc.queryForObject(
                                "SELECT status FROM goodle_human_interactions WHERE run_id=?",
                                String.class,
                                cancelledWait.getRunId()));
            });
        } finally {
            tools.unregister("upgrade_lookup");
            server.stop(0);
        }
    }
}
