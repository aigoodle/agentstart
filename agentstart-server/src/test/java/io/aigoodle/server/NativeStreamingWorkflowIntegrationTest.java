package io.aigoodle.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.common.context.*;
import io.aigoodle.model.provider.*;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.observability.metering.ModelObservation;
import io.aigoodle.observability.service.LlmMetricsService;
import io.aigoodle.telemetry.api.ObservationTracer;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.service.PersistentWorkflowRunner;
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
            "spring.datasource.url=jdbc:h2:mem:native-stream;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.channel.backfill-enabled=false",
            "management.health.redis.enabled=false",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/native-stream-${random.uuid}"
        })
class NativeStreamingWorkflowIntegrationTest {
    @Autowired
    io.aigoodle.web.controller.NativeKnowledgeMigrationController migrationController;

    @Autowired
    PersistentWorkflowRunner runner;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    LlmMetricsService metrics;

    @Autowired
    ObservationTracer tracer;

    @MockitoBean
    ModelService models;

    @Test
    void nativeStreamPersistsFinalNodeUsageAndMetersOneProviderCall() throws Exception {
        var calls = new AtomicInteger();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            String data =
                    "data: {\"id\":\"native\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"verified\"},\"finish_reason\":null}]}\n\n"
                            + "data: {\"id\":\"native\",\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"total_tokens\":12}}\n\ndata: [DONE]\n\n";
            var bytes = data.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            var endpoint = ModelEndpoint.builder()
                    .tenantId("credential-owner")
                    .providerName("openai-compatible")
                    .modelName("native-stream")
                    .apiKey("offline")
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                    .build();
            var model = ModelObservation.chat(
                    BuiltinModelProviders.custom().createChatModel(endpoint), endpoint, metrics, tracer);
            when(models.getChatModel("default", "native")).thenReturn(model);
            when(models.getModelClient("default", "native")).thenReturn(ModelClient.create(model));
            var graph = new WorkflowGraph();
            graph.addNode(NodeDef.of("start", NodeType.START));
            graph.addNode(
                    NodeDef.of("llm", NodeType.LLM).with("modelId", "native").with("prompt", "question"));
            graph.addNode(NodeDef.of("answer", NodeType.ANSWER).with("answer", "{{#llm.text#}}"));
            graph.addNode(NodeDef.of("end", NodeType.END));
            graph.addEdge(EdgeDef.of("start", "llm"));
            graph.addEdge(EdgeDef.of("llm", "answer"));
            graph.addEdge(EdgeDef.of("answer", "end"));
            var sink = new ChatStreamSink(ignored -> {});
            var result = UserContextHolder.callAs(
                    CurrentUser.builder()
                            .tenantId("default")
                            .userId("native-user")
                            .build(),
                    () -> runner.start(
                            "default",
                            "native-workflow",
                            "1",
                            graph,
                            Map.of(),
                            "native-conversation",
                            WorkflowRunOptions.defaults().withAppId("native-app"),
                            null,
                            sink));
            assertEquals(WorkflowRunStatus.SUCCEEDED, result.getStatus(), result.getError());
            assertEquals("verified", sink.accumulated());
            assertEquals(1, calls.get());
            assertEquals(
                    12L,
                    jdbc.queryForObject(
                            "SELECT token_count FROM goodle_workflow_run_nodes WHERE tenant_id='default' AND run_id=? AND node_id='llm'",
                            Long.class,
                            result.getRunId()));
            assertEquals(
                    12L,
                    jdbc.queryForObject(
                            "SELECT SUM(total_tokens) FROM goodle_llm_calls WHERE tenant_id='default' AND run_id=? AND node_id='llm'",
                            Long.class,
                            result.getRunId()));
            assertEquals(
                    1L,
                    jdbc.queryForObject(
                            "SELECT COUNT(*) FROM goodle_llm_calls WHERE model='native-stream'", Long.class));
            verify(models, times(1)).getChatModel(anyString(), anyString());
        } finally {
            server.stop(0);
        }
    }
}
