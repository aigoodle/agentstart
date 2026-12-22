package io.aigoodle.server;

import static io.aigoodle.server.NativeAgentTestModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.model.*;
import io.aigoodle.common.context.*;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.service.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Flux;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:agentorchestration;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.channel.backfill-enabled=false",
            "management.health.redis.enabled=false",
            "spring-agent.agentscope.memory.enabled=false",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/agentscope-chain-${random.uuid}",
            "spring-agent.agentscope.workspace=${java.io.tmpdir}/agentstart-orchestration-test"
        })
class AgentWorkflowOrchestrationIntegrationTest {
    @Autowired
    PersistentWorkflowRunner runner;

    @Autowired
    HumanInteractionService interactions;

    @Autowired
    ToolRegistry tools;

    @MockitoBean
    ModelService models;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    io.aigoodle.connector.execution.ConnectorExecutionGateway connectors;

    @Autowired
    WorkflowCheckpointStore store;

    @MockitoBean
    io.aigoodle.agent.service.AgentVersionService versions;

    @Autowired
    io.aigoodle.web.controller.A2aController a2a;

    @MockitoBean
    io.aigoodle.workflow.a2a.A2aClient remote;

    @Autowired
    io.aigoodle.agent.runtime.AgentRunStore agentStore;

    private volatile boolean routing;
    private final AtomicInteger routerCalls = new AtomicInteger();
    private static final String TOOL = "workflow_probe_counter";
    private final AtomicInteger toolCalls = new AtomicInteger();
    private final AtomicInteger calls = new AtomicInteger();
    private final List<Boolean> toolVisible = new CopyOnWriteArrayList<>();
    private final List<Boolean> priorItem = new CopyOnWriteArrayList<>();
    private volatile Map<String, Object> executed;
    private volatile CyclicBarrier barrier;
    private volatile boolean askForTool;

    @Test
    void workflowContractsAndResumableApprovals() {
        configure();
        UserContextHolder.runAs(
                CurrentUser.builder().userId("local-review").tenantId("default").build(), this::run);
    }

    private void configure() {
        tools.register(new ToolDefinition() {
            public String name() {
                return TOOL;
            }

            public String description() {
                return "Increment an in-memory counter";
            }

            public String inputSchema() {
                return "{\"type\":\"object\",\"properties\":{\"label\":{\"type\":\"string\"}},\"required\":[\"label\"]}";
            }

            public Object execute(Map<String, Object> input) {
                executed = Map.copyOf(input);
                return toolCalls.incrementAndGet();
            }
        });
        Model model = new Model() {
            public String getModelName() {
                return "offline";
            }

            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                int number = calls.incrementAndGet();
                toolVisible.add(tools.stream().anyMatch(t -> TOOL.equals(t.getName())));
                priorItem.add(messages.stream().anyMatch(m -> "FIRST_ITEM".equals(m.getTextContent())));
                if (tools.stream().anyMatch(t -> "generate_response".equals(t.getName())))
                    return Flux.just(response(io.agentscope.core.message.ToolUseBlock.builder()
                            .id("structured-" + number)
                            .name("generate_response")
                            .input(Map.of("response", Map.of("amount", 7)))
                            .content("{\"response\":{\"amount\":7}}")
                            .build()));
                if (routing && routerCalls.getAndIncrement() == 0) {
                    assertTrue(tools.isEmpty());
                    return Flux.just(response(text("2")));
                }
                boolean used = messages.stream()
                        .flatMap(m -> m.getContent().stream())
                        .anyMatch(ToolResultBlock.class::isInstance);
                if (askForTool && !used) {
                    var b = barrier;
                    if (b != null) {
                        try {
                            b.await(5, TimeUnit.SECONDS);
                        } catch (Exception failure) {
                            throw new IllegalStateException(failure);
                        }
                    }
                    return Flux.just(response(tool("probe-" + number, TOOL, "{}")));
                }
                return Flux.just(response(text("OK")));
            }
        };
        var endpoint = ModelEndpoint.builder()
                .modelName("offline")
                .providerName("qwen")
                .modelType(ModelType.LLM)
                .build();
        when(models.getDefaultInstance("default", ModelType.LLM)).thenReturn(instance("offline", endpoint, model));
    }

    private static NodeDef agent(String id) {
        return NodeDef.of(id, NodeType.AGENT).with("memoryEnabled", false).with("query", "review");
    }

    private static NodeDef approval(String id) {
        return agent(id)
                .with("tools", List.of(Map.of("name", TOOL, "presetParameters", Map.of("label", "preset"))))
                .with("approvalRequiredTools", List.of(TOOL));
    }

    private static WorkflowGraph path(NodeDef node, NodeDef last) {
        return new WorkflowGraph()
                .addNode(NodeDef.of("start", NodeType.START))
                .addNode(node)
                .addNode(last)
                .addEdge(EdgeDef.of("start", node.getId()))
                .addEdge(EdgeDef.of(node.getId(), last.getId()));
    }

    private static NodeDef end(String ref) {
        return NodeDef.of("end", NodeType.END).with("outputs", Map.of("answer", "{{#" + ref + "#}}"));
    }

    private WorkflowRunResult start(WorkflowGraph graph, ChatStreamSink sink) {
        return runner.start(
                "default",
                "probe",
                "v1",
                graph,
                Map.of("items", List.of("one")),
                UUID.randomUUID().toString(),
                WorkflowRunOptions.defaults().withAppId("probe"),
                null,
                sink);
    }

    private WorkflowRunResult signal(WorkflowRunResult result, String action) {
        assertEquals(WorkflowRunStatus.WAITING, result.getStatus(), result.getError());
        var wait = result.getWaitRequest();
        var fields = (Map<?, ?>) wait.inputSchema().get("properties");
        var key = fields.keySet().iterator().next().toString();
        assertTrue(((Map<?, ?>) fields.get(key)).get("description").toString().contains("preset"));
        return runner.signal(
                        "default",
                        result.getRunId(),
                        wait.resumeToken(),
                        UUID.randomUUID().toString(),
                        Map.of(key, action),
                        WorkflowRunOptions.defaults())
                .runResult();
    }

    private void run() {
        for (var node : List.of(agent("agent"), agent("agent").with("tools", List.of()))) {
            toolVisible.clear();
            var result = start(path(node, end("agent.usage.modelCalls")), null);
            assertTrue(result.isSuccess(), result.getError());
            assertEquals("1", result.getOutputs().get("answer").toString());
            assertEquals(List.of(false), toolVisible);
        }
        for (var node : List.of(
                agent("agent").with("tools", "invalid"),
                agent("agent").with("strategy", "RECAT"),
                agent("agent").with("maxTotalTokens", -1),
                agent("agent").with("agentSource", "AUTO"))) {
            assertThrows(PlatformException.class, () -> new WorkflowCompiler().compile(path(node, end("agent.text"))));
        }
        assertThrows(PlatformException.class, () -> new WorkflowCompiler()
                .compile(path(agent("agent"), end("agent.unavailable"))));
        for (boolean stream : List.of(false, true)) {
            var sink = new ChatStreamSink(chunk -> {});
            var graph = path(
                    agent("agent").with("tools", List.of()).with("streamOutput", stream),
                    NodeDef.of("answer", NodeType.ANSWER).with("answer", "{{#agent.text#}}"));
            var answer = start(graph, sink);
            assertEquals("OK", sink.accumulated());
        }
        for (boolean memory : List.of(false, true)) {
            priorItem.clear();
            var child = path(
                    agent("child")
                            .with("memoryEnabled", memory)
                            .with("tools", List.of())
                            .with("query", "{{#sys.item#}}"),
                    end("child.text"));
            var graph = path(
                    NodeDef.of("loop", NodeType.ITERATION)
                            .with("subGraph", child)
                            .with("inputList", "sys.items"),
                    end("loop.output"));
            var batch = runner.start(
                    "default",
                    "probe",
                    "v1",
                    graph,
                    Map.of("items", List.of("FIRST_ITEM", "SECOND_ITEM")),
                    UUID.randomUUID().toString(),
                    WorkflowRunOptions.defaults().withAppId("probe"));
            assertTrue(batch.isSuccess(), batch.getError());
            assertEquals(List.of(true, false), priorItem);
        }
        var structured = start(
                path(
                        agent("amount")
                                .with("structOutputEnabled", true)
                                .with(
                                        "structOutput",
                                        Map.of(
                                                "type",
                                                "object",
                                                "properties",
                                                Map.of("amount", Map.of("type", "integer")),
                                                "required",
                                                List.of("amount"))),
                        end("amount.struct.amount")),
                null);
        assertTrue(structured.isSuccess(), structured.getError());
        assertEquals("7", structured.getOutputs().get("answer").toString());
        remoteTask();
        askForTool = true;
        var single = start(path(approval("agent"), end("agent.text")), null);
        assertThrows(PlatformException.class, () -> signal(single, "INVALID"));
        assertEquals(0, toolCalls.get());
        assertTrue(signal(single, "APPROVE").isSuccess());
        assertEquals(Map.of("label", "preset"), executed);
        for (boolean keepGoing : List.of(false, true)) {
            var child = path(approval("child"), end("child.text"));
            var iterator = NodeDef.of("loop", NodeType.ITERATION)
                    .with("subGraph", child)
                    .with("inputList", "sys.items")
                    .with("continueOnError", keepGoing);
            var nested = start(path(iterator, end("loop.output")), null);
            int before = toolCalls.get();
            var done = signal(nested, "APPROVE");
            assertTrue(done.isSuccess(), done.getError());
            assertTrue(done.getOutputs().toString().contains("OK"));
            assertEquals(before + 1, toolCalls.get());
        }
        var child = path(approval("child"), end("child.text"));
        var cancelled = start(
                path(
                        NodeDef.of("loop", NodeType.ITERATION)
                                .with("subGraph", child)
                                .with("inputList", "sys.items"),
                        end("loop.output")),
                null);
        var childRun =
                cancelled.getWaitRequest().inputSchema().get("x-agent-run-id").toString();
        assertTrue(runner.cancel("default", cancelled.getRunId(), "cancel test"));
        assertEquals(
                io.aigoodle.agent.runtime.AgentRunStatus.CANCELLED,
                agentStore.find("default", childRun).orElseThrow().status());
        toolCalls.set(0);
        barrier = new CyclicBarrier(2);
        var parallel = path(approval("left"), end("left.text"))
                .addNode(approval("right"))
                .addEdge(EdgeDef.of("start", "right"))
                .addEdge(EdgeDef.of("right", "end"));
        var both = start(parallel, null);
        barrier = null;
        long waiting = store.nodes("default", both.getRunId()).stream()
                .filter(n -> "WAITING".equals(n.getStatus()))
                .count();
        assertEquals(2, waiting);
        var remaining = signal(both, "APPROVE");
        assertEquals(1, toolCalls.get());
        assertNotEquals(both.getWaitingNodeId(), remaining.getWaitingNodeId());
        var done = signal(remaining, "APPROVE");
        assertTrue(done.isSuccess(), done.getError());
        assertEquals(2, toolCalls.get());
        automaticHandoff();
    }

    private void remoteTask() {
        when(remote.send(
                        org.mockito.ArgumentMatchers.eq("default"),
                        org.mockito.ArgumentMatchers.eq("partner"),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.eq("review"),
                        org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new io.aigoodle.workflow.a2a.A2aClient.Reply(null, "task", "remote-context"));
        when(remote.fetch(
                        org.mockito.ArgumentMatchers.eq("default"),
                        org.mockito.ArgumentMatchers.eq("partner"),
                        org.mockito.ArgumentMatchers.eq("task"),
                        org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new io.aigoodle.workflow.a2a.A2aClient.Reply("delivered", "task", "remote-context"));
        var graph = path(agent("remote").with("agentSource", "A2A").with("peerId", "partner"), end("remote.text"));
        var initial = start(graph, null);
        assertTrue(WorkflowService.automaticWait(initial), initial.getError());
        var checkpoint = store.require("default", initial.getRunId());
        assertTrue(checkpoint.getVariablePoolJson().contains("_a2aMessageId"));
        var resumed = runner.wakeSleep(checkpoint);
        assertTrue(resumed.isSuccess(), resumed.getError());
        assertEquals("delivered", resumed.getOutputs().get("answer"));
        org.mockito.Mockito.verify(remote)
                .send(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyLong());
        var pending = start(graph, null);
        assertTrue(runner.cancel("default", pending.getRunId(), "cancel test"));
        org.mockito.Mockito.verify(remote).cancel("default", "partner", "task");
        var nested = start(
                path(
                        NodeDef.of("loop", NodeType.ITERATION)
                                .with("subGraph", graph)
                                .with("inputList", "sys.items"),
                        end("loop.output")),
                null);
        assertTrue(WorkflowService.automaticWait(nested), nested.getError());
        assertTrue(runner.cancel("default", nested.getRunId(), "cancel nested task"));
        org.mockito.Mockito.verify(remote, org.mockito.Mockito.times(2)).cancel("default", "partner", "task");
    }

    private void automaticHandoff() {
        routing = true;
        var published = io.aigoodle.agent.api.AgentDefinition.builder()
                .id("sales")
                .tenantId("default")
                .runtimeType("AGENTSCOPE")
                .name("sales")
                .instructions("Answer the question")
                .memoryEnabled(false)
                .toolNames(List.of(TOOL))
                .toolSelectionConfigured(true)
                .approvalRequiredTools(Set.of(TOOL))
                .toolParameterPresets(Map.of(TOOL, Map.of("label", "preset")))
                .build();
        when(versions.definition("default", "sales", "v2")).thenReturn(published);
        var node = agent("choose")
                .with("agentSource", "AUTO")
                .with("maxModelCalls", 3)
                .with(
                        "candidates",
                        List.of(
                                Map.of("peerId", "unused", "description", "support"),
                                Map.of("appId", "sales", "versionId", "v2", "description", "sales")));
        var graph = path(
                node,
                NodeDef.of("end", NodeType.END)
                        .with(
                                "outputs",
                                Map.of(
                                        "agent",
                                        "{{#choose.selectedAgent#}}",
                                        "answer",
                                        "{{#choose.text#}}",
                                        "calls",
                                        "{{#choose.usage.modelCalls#}}",
                                        "router",
                                        "{{#choose.routeRunId#}}")));
        var pending = start(graph, null);
        var done = signal(pending, "APPROVE");
        assertTrue(done.isSuccess(), done.getError());
        assertEquals("sales@v2", done.getOutputs().get("agent"));
        assertEquals("OK", done.getOutputs().get("answer"));
        assertEquals("3", done.getOutputs().get("calls").toString());
        assertFalse(done.getOutputs().get("router").toString().isBlank());
        assertEquals(3, routerCalls.get());
        assertEquals(3, toolCalls.get());
        org.mockito.Mockito.verify(versions).definition("default", "sales", "v2");
        assertEquals(404, a2a.card("not-exported").getStatusCode().value());
    }
}
