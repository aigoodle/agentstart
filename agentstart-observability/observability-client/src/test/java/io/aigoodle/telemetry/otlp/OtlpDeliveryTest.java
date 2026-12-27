package io.aigoodle.telemetry.otlp;

import static org.assertj.core.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.TelemetryAutoConfiguration;
import io.opentelemetry.proto.collector.trace.v1.*;
import io.opentelemetry.proto.trace.v1.*;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.*;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OtlpDeliveryTest {
    private HttpServer receiver;
    private String url;
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TelemetryAutoConfiguration.class, OtlpAutoConfiguration.class))
            .withPropertyValues("spring-agent.telemetry.flush-interval-millis=60000");
    private static final String BASE = "spring-agent.telemetry.otlp.targets.";

    private record Request(
            String path,
            String contentType,
            String key,
            String project,
            String agent,
            String environment,
            ExportTraceServiceRequest body) {}

    private final List<Request> received = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws Exception {
        receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        receiver.createContext("/", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                String path = exchange.getRequestURI().getPath();
                var body = ExportTraceServiceRequest.parseFrom(exchange.getRequestBody());
                received.add(new Request(
                        path,
                        headers.getFirst("Content-Type"),
                        headers.getFirst("x-api-key"),
                        headers.getFirst("Langsmith-Project"),
                        headers.getFirst("Langsmith-Agent-Id"),
                        headers.getFirst("Langsmith-Agent-Environment"),
                        body));
                if (path.startsWith("/partial")) {
                    byte[] bytes = ExportTraceServiceResponse.newBuilder()
                            .setPartialSuccess(
                                    ExportTracePartialSuccess.newBuilder().setRejectedSpans(1))
                            .build()
                            .toByteArray();
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } else if (path.startsWith("/retry") && received.size() == 1) exchange.sendResponseHeaders(503, -1);
                else exchange.sendResponseHeaders(path.startsWith("/invalid") ? 401 : 200, -1);
            }
        });
        receiver.start();
        url = "http://127.0.0.1:" + receiver.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        if (receiver != null) receiver.stop(0);
    }

    @Test
    void sendsTerminalSnapshotsOnlyAndPreservesIdsAcrossIndependentDestinations() {
        var snapshots = new ArrayList<RunUpdate>();
        context.withBean(ObservationSink.class, () -> snapshots::addAll)
                .withPropertyValues(
                        BASE + "collector.enabled=true",
                        BASE + "collector.traces-endpoint=" + url + "/v1/traces",
                        BASE + "ls.enabled=true",
                        BASE + "ls.type=langsmith",
                        BASE + "ls.api-key=test-only",
                        BASE + "ls.traces-endpoint=" + url + "/otel/v1/traces",
                        BASE + "ls.project=project",
                        BASE + "ls.tenant-ids=one",
                        BASE + "ls.capture-content=true")
                .run(ctx -> {
                    var delivery = ctx.getBean(OtlpRunExporter.class);
                    var tracer = ctx.getBean(ObservationTracer.class);
                    var root = tracer.start(
                            "workflow",
                            RunType.chain,
                            Map.of("query", "example question", "apiKey", "secret-input"),
                            Map.of("tenant_id", "one", "workflow_id", "w1", "conversation_id", "c"));
                    try (var scope = ObservationContext.open(root.context())) {
                        var llm = tracer.start("model", RunType.llm, Map.of(), Map.of("provider", "offline"));
                        llm.parameters(Map.of("temperature", 0.2, "max_tokens", 12, "secret", "sensitive-param"));
                        llm.event("new_token", Map.of("raw", "private-token"));
                        llm.metadata(Map.of("usage", Map.of("input_tokens", 7, "outputTokens", 4)));
                        llm.success();
                        llm.close();
                        var tool = tracer.start("lookup", RunType.tool, Map.of(), Map.of());
                        tool.failure(new RuntimeException("private-error"));
                    }
                    root.end("waiting", null);
                    tracer.start("other", RunType.chain, Map.of(), Map.of("tenant_id", "two"))
                            .success();
                    assertThat(snapshots).hasSizeGreaterThan(4);
                    assertThat(delivery.delivery("two")).hasSize(1);
                    assertThat(delivery.delivery("one").toString()).doesNotContain("test-only", "127.0.0.1");
                    assertThat(received).isEmpty();
                });
        assertThat(received).hasSize(2);
        var ls = received.stream()
                .filter(r -> r.path.startsWith("/otel"))
                .findFirst()
                .orElseThrow();
        var otlp = received.stream()
                .filter(r -> r.path.equals("/v1/traces"))
                .findFirst()
                .orElseThrow();
        assertThat(ls.key).isEqualTo("test-only");
        assertThat(ls.contentType).isEqualTo("application/x-protobuf");
        assertThat(ls.project).isEqualTo("project");
        assertThat(otlp.key).isNull();
        assertThat(otlp.body.toString()).doesNotContain("langsmith.", "example question");
        assertThat(ls.body.toString())
                .contains("example question", "interrupted", "[REDACTED]")
                .doesNotContain("sensitive-param", "secret-input", "private-error", "private-token", "test-only");
        var spans = ls.body.getResourceSpans(0).getScopeSpans(0).getSpansList();
        assertThat(spans).hasSize(3);
        assertThat(otlp.body.getResourceSpans(0).getScopeSpans(0).getSpansCount())
                .isEqualTo(4);
        Span root = spans.getLast(), llm = spans.getFirst();
        assertThat(root.getParentSpanId().size()).isZero();
        assertThat(root.getTraceId().size()).isEqualTo(16);
        assertThat(root.getSpanId().size()).isEqualTo(8);
        assertThat(llm.getParentSpanId()).isEqualTo(root.getSpanId());
        assertThat(llm.getTraceId()).isEqualTo(root.getTraceId());
        assertThat(llm.getEndTimeUnixNano()).isGreaterThanOrEqualTo(llm.getStartTimeUnixNano());
        assertThat(llm.getEvents(0).getName()).isEqualTo("new_token");
        assertThat(llm.getKind()).isEqualTo(Span.SpanKind.SPAN_KIND_CLIENT);
        assertThat(llm.getAttributesList())
                .anyMatch(a -> a.getKey().equals("gen_ai.usage.input_tokens")
                        && a.getValue().getIntValue() == 7)
                .anyMatch(a -> a.getKey().equals("gen_ai.usage.output_tokens")
                        && a.getValue().getIntValue() == 4)
                .anyMatch(a -> a.getKey().equals("gen_ai.request.temperature")
                        && a.getValue().getDoubleValue() == 0.2);
        assertThat(spans.get(1).getStatus().getCode()).isEqualTo(Status.StatusCode.STATUS_CODE_ERROR);
    }

    @Test
    void routesAgentAndExportsOptedInTextPartsWithoutInternalFields() {
        context.withPropertyValues(
                        BASE + "ls.enabled=true",
                        BASE + "ls.type=langsmith",
                        BASE + "ls.api-key=test-only",
                        BASE + "ls.traces-endpoint=" + url + "/otel/v1/traces",
                        BASE + "ls.agent-id=weather-agent",
                        BASE + "ls.agent-environment=staging",
                        BASE + "ls.capture-content=true")
                .run(ctx -> {
                    var tracer = ctx.getBean(ObservationTracer.class);
                    var parent = tracer.start(
                            "agent/Weather",
                            RunType.chain,
                            Map.of("resumeToken", "secret-form-key", "set-cookie", "private-cookie"),
                            Map.of("app_id", "a1"));
                    try (var scope = ObservationContext.open(parent.context())) {
                        var llm = tracer.start(
                                "model",
                                RunType.llm,
                                Map.of(
                                        "messages",
                                        List.of(
                                                Map.of(
                                                        "role",
                                                        "user",
                                                        "content",
                                                        List.of(Map.of("type", "text", "text", "forecast"))),
                                                Map.of("role", "tool", "content", "private-tool"))),
                                Map.of("finish_reason", "STOP"));
                        llm.outputs(Map.of(
                                "content",
                                List.of(
                                        Map.of("type", "thinking", "text", "private-thought"),
                                        Map.of("text", "sun"),
                                        Map.of("text", "ny"))));
                        llm.success();
                    }
                    parent.cancel("private-reason");
                });
        assertThat(received).hasSize(1);
        Request request = received.getFirst();
        assertThat(request.agent).isEqualTo("weather-agent");
        assertThat(request.environment).isEqualTo("staging");
        assertThat(request.project).isNull();
        assertThat(request.body.toString())
                .contains("forecast", "sunny", "invoke_agent", "cancelled")
                .doesNotContain("private-", "secret-form-key");
        var llm = request.body.getResourceSpans(0).getScopeSpans(0).getSpans(0);
        for (String key : List.of("gen_ai.input.messages", "gen_ai.output.messages", "gen_ai.response.finish_reasons"))
            assertThat(llm.getAttributesList())
                    .anyMatch(a -> a.getKey().equals(key) && a.getValue().hasArrayValue());
    }

    @Test
    void limitsQueueAndDoesNotRetryPartialSuccessOrUnauthorized() {
        context.withPropertyValues(
                        "spring-agent.telemetry.otlp.queue-capacity=1",
                        BASE + "bad.enabled=true",
                        BASE + "bad.traces-endpoint=" + url + "/invalid",
                        BASE + "part.enabled=true",
                        BASE + "part.traces-endpoint=" + url + "/partial")
                .run(ctx -> {
                    var exporter = ctx.getBean(OtlpRunExporter.class);
                    var tracer = ctx.getBean(ObservationTracer.class);
                    for (int i = 0; i < 2; i++)
                        tracer.start("step", RunType.chain, Map.of(), Map.of()).success();
                    exporter.close();
                    assertThat(exporter.delivery("t")).hasSize(2).allSatisfy(item -> {
                        assertThat(item)
                                .containsEntry("pending", 0L)
                                .containsEntry("failedBatches", 1L)
                                .containsEntry("droppedSpans", 2L);
                        assertThat(item.get("lastError")).isIn("partial_success", "http_401");
                    });
                });
        assertThat(received).hasSize(2);
    }

    @Test
    void retriesTransientFailureAndSurvivesBrokenLocalSink() {
        context.withBean(ObservationSink.class, () -> updates -> {
                    throw new IllegalStateException("offline");
                })
                .withPropertyValues(BASE + "a.enabled=true", BASE + "a.traces-endpoint=" + url + "/retry")
                .run(ctx -> {
                    var tracer = ctx.getBean(ObservationTracer.class);
                    tracer.start("step", RunType.retriever, Map.of(), Map.of()).success();
                    var exporter = ctx.getBean(OtlpRunExporter.class);
                    exporter.close();
                    assertThat(exporter.delivery("x").getFirst()).containsEntry("sentSpans", 1L);
                });
        assertThat(received).hasSize(2);
        assertThat(received.getFirst().body).isEqualTo(received.getLast().body);
    }

    @Test
    void optInAndInvalidConfig() {
        context.run(ctx -> {
            assertThat(ctx.getBean(OtlpRunExporter.class).delivery("t")).isEmpty();
            assertThat(ctx.getBean(ObservationTracer.class)).isSameAs(ObservationTracer.NOOP);
        });
        context.withPropertyValues("spring-agent.telemetry.enabled=false", BASE + "a.enabled=true")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(OtlpRunExporter.class));
        context.withPropertyValues(
                        BASE + "a.enabled=true", BASE + "a.type=langsmith", BASE + "a.traces-endpoint=" + url)
                .run(ctx -> assertThat(ctx).hasFailed());
        context.withPropertyValues(
                        BASE + "a.enabled=true",
                        BASE + "a.type=langsmith",
                        BASE + "a.traces-endpoint=" + url,
                        BASE + "a.api-key=k",
                        BASE + "a.project=p",
                        BASE + "a.agent-id=abc",
                        BASE + "a.agent-environment=staging")
                .run(ctx -> assertThat(ctx).hasFailed());
        context.withPropertyValues(
                        BASE + "a.enabled=true",
                        BASE + "a.traces-endpoint=http://external.example/v1/traces",
                        BASE + "a.capture-content=true")
                .run(ctx -> assertThat(ctx).hasFailed());
        assertThat(received).isEmpty();
    }
}
