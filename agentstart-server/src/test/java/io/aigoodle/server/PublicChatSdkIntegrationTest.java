package io.aigoodle.server;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionStreamOptions;
import com.sun.net.httpserver.HttpServer;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentUsage;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.agent.service.*;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import io.aigoodle.model.runtime.ChatModelDecorator;
import io.aigoodle.model.runtime.ModelInstance;
import io.aigoodle.model.runtime.ModelInstanceFactory;
import io.aigoodle.model.service.*;
import io.aigoodle.workflow.service.WorkflowService;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.Span;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Loopback only. Real HTTP, application versions, API keys, OpenAI Java client and OTLP wire bytes. */
@SpringBootTest(
        classes = GoodleServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "server.address=127.0.0.1",
            "spring.datasource.url=jdbc:h2:mem:publicsdk;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=invocation-integration-test-secret",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/chat-sdk-${random.uuid}",
            "spring-agent.telemetry.flush-interval-millis=100",
            "spring-agent.telemetry.otlp.targets.langsmith.enabled=false",
            "spring-agent.telemetry.otlp.targets.collector.enabled=true",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false",
            "spring-agent.channel.backfill-enabled=false",
            "spring-agent.agentscope.memory.enabled=false"
        })
@AutoConfigureWebTestClient
class PublicChatSdkIntegrationTest {
    @Value("${local.server.port}")
    int port;

    @Autowired
    WebTestClient http;

    @Autowired
    AppService apps;

    @Autowired
    AppApiTokenService tokens;

    @Autowired
    WorkflowService workflows;

    @Autowired
    AgentVersionService versions;

    @Autowired
    ModelService models;

    @Autowired
    ChatModelDecorator.DirectObservation observation;

    @Autowired
    ProviderDefinitionSeeder catalog;

    @Autowired
    ProviderCredentialService credentials;

    @MockitoBean
    ModelInstanceFactory factory;

    @MockitoSpyBean
    AgentRuntimeRegistry runtimes;

    private static HttpServer collector;
    private static final List<Span> spans = new CopyOnWriteArrayList<>();
    private static final List<Span> langsmith = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void receiver(DynamicPropertyRegistry registry) throws Exception {
        collector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> {
            try (exchange) {
                var request = ExportTraceServiceRequest.parseFrom(exchange.getRequestBody());
                request.getResourceSpansList()
                        .forEach(r -> r.getScopeSpansList().forEach(s -> spans.addAll(s.getSpansList())));
                exchange.sendResponseHeaders(200, -1);
            }
        });
        collector.createContext("/otel/v1/traces", exchange -> {
            try (exchange) {
                if (!"mock-key".equals(exchange.getRequestHeaders().getFirst("x-api-key"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                var batch = ExportTraceServiceRequest.parseFrom(exchange.getRequestBody());
                batch.getResourceSpansList().forEach(resource -> resource.getScopeSpansList()
                        .forEach(scope -> langsmith.addAll(scope.getSpansList())));
                exchange.sendResponseHeaders(200, -1);
            }
        });
        collector.start();
        registry.add(
                "spring-agent.telemetry.otlp.targets.langsmith.traces-endpoint",
                () -> "http://127.0.0.1:" + collector.getAddress().getPort() + "/otel/v1/traces");
        registry.add("spring-agent.telemetry.otlp.targets.langsmith.api-key", () -> "mock-key");
        registry.add("spring-agent.telemetry.otlp.targets.langsmith.enabled", () -> true);
        registry.add("spring-agent.telemetry.otlp.targets.langsmith.project", () -> "offline");
        registry.add("spring-agent.telemetry.otlp.targets.langsmith.agent-id", () -> "");
        registry.add("spring-agent.telemetry.otlp.targets.langsmith.agent-environment", () -> "");
        registry.add(
                "spring-agent.telemetry.otlp.targets.collector.traces-endpoint",
                () -> "http://127.0.0.1:" + collector.getAddress().getPort() + "/v1/traces");
    }

    @AfterAll
    static void shutdown() {
        if (collector != null) collector.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"agent", "workflow", "chatflow"})
    void discoverCallStreamAndRevoke(String mode) throws Exception {
        String code = "sdk-" + mode;
        try (var scope = UserContextHolder.openScope(
                CurrentUser.builder().userId("demo-user").tenantId("default").build())) {
            var request = SaveAppRequest.builder()
                    .tenantId("default")
                    .name(code)
                    .appCode(code)
                    .mode(mode);
            boolean agent = mode.equals("agent");
            if (agent) {
                catalog.seedProvider("vllm");
                credentials.upsertPrimary(
                        "default", "vllm", Map.of("apiKey", "offline-only", "baseUrl", "http://127.0.0.1:1/v1"));
                models.register(ModelRegistration.builder()
                        .tenantId("default")
                        .providerName("vllm")
                        .modelName("bound-model")
                        .modelType(ModelType.LLM)
                        .credentials(Map.of("apiKey", "offline-only"))
                        .build());
                request.modelProvider("vllm").modelName("bound-model").instructions("published");
            }
            String id = apps.create(request.build()).getId();
            if (agent) {
                versions.publish("default", id, "demo-user", "v1");
                doAnswer(call -> {
                            var turn = call.<AgentRequest>getArgument(1);
                            var response = AgentResponse.forConversation(turn.getConversationId())
                                    .complete(turn.getQuery());
                            response.setRunId("run-sdk");
                            response.setUsage(new AgentUsage(11, 2, 0, 0, 0, 0, 1));
                            return response;
                        })
                        .when(runtimes)
                        .run(any(), any(), any(), any());
            } else {
                workflows.save(
                        id,
                        "default",
                        code,
                        mode,
                        JsonUtils.mapper()
                                .readTree(
                                        """
                        {"nodes":[{"id":"s","type":"START","data":{"variables":[]}},
                         {"id":"end","type":"END","data":{"outputs":{"answer":"{{#s.query#}}"}}}],
                         "edges":[{"source":"s","target":"end"}]}
                        """));
                apps.bindPublishedWorkflow(
                        id, workflows.publishDraft(id, "v1", "demo-user").getId());
            }
            String key = tokens.create(id, "default", "sdk", "app").getToken();
            var before = apps.require("default", id);
            var sdk = OpenAIOkHttpClient.builder()
                    .baseUrl("http://127.0.0.1:" + port + "/agent-start/v1")
                    .apiKey(key)
                    .maxRetries(0)
                    .build();
            try {
                assertThatThrownBy(() -> sdk.models().list())
                        .isInstanceOf(com.openai.errors.PermissionDeniedException.class);
                access(id, true);
                assertThat(sdk.models().list().data()).extracting(m -> m.id()).containsExactly(code);
                var params = ChatCompletionCreateParams.builder()
                        .model(code)
                        .addUserMessage("offline reply")
                        .build();
                var reply = sdk.chat().completions().create(params);
                assertThat(reply.choices().getFirst().message().content()).contains("offline reply");
                if (agent) assertThat(reply.usage().orElseThrow().totalTokens()).isEqualTo(13);
                try (var stream = sdk.chat().completions().createStreaming(params)) {
                    StringBuilder received = new StringBuilder();
                    stream.stream().forEach(chunk -> chunk.choices()
                            .forEach(c -> c.delta().content().ifPresent(received::append)));
                    assertThat(received.toString()).isEqualTo("offline reply");
                }
                access(id, false);
                assertThatThrownBy(() -> sdk.chat().completions().create(params))
                        .isInstanceOf(com.openai.errors.PermissionDeniedException.class);
                var after = apps.require("default", id);
                assertThat(after.getPublished()).isTrue();
                assertThat(after.getWorkflowId()).isEqualTo(before.getWorkflowId());
                assertThat(after.getModelName()).isEqualTo(before.getModelName());
                if (!agent) verifyTrace(id);
            } finally {
                sdk.close();
            }
        }
    }

    @Test
    void sdkHistoryAndOptionsReachOnlyTheSelectedNodeAndUsageSurvivesStreaming() throws Exception {
        var requests = new CopyOnWriteArrayList<String>();
        collector.createContext("/model/v1/chat/completions", exchange -> {
            try (exchange) {
                requests.add(
                        new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                var data =
                        """
                    data: {"id":"offline","choices":[{"index":0,"delta":{"content":"sunny"},"finish_reason":"stop"}]}

                    data: {"id":"offline","choices":[],"usage":{"prompt_tokens":10,"completion_tokens":2,"total_tokens":12}}

                    data: [DONE]

                    """
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        var endpoint = ModelEndpoint.builder()
                .providerName("openai-compatible")
                .modelName("local-weather")
                .apiKey("offline")
                .baseUrl("http://127.0.0.1:" + collector.getAddress().getPort() + "/model/v1")
                .build();
        var observed = observation.decorate(BuiltinModelProviders.custom().createChatModel(endpoint), endpoint);
        doAnswer(call ->
                        ModelInstance.forChat(call.<ModelEndpoint>getArgument(0).getId(), endpoint, observed))
                .when(factory)
                .getOrCreate(any());
        try (var scope = UserContextHolder.openScope(
                CurrentUser.builder().userId("demo-user").tenantId("default").build())) {
            catalog.seedProvider("vllm");
            credentials.upsertPrimary(
                    "default", "vllm", Map.of("apiKey", "offline-only", "baseUrl", "http://127.0.0.1:1/v1"));
            var model = models.register(ModelRegistration.builder()
                    .tenantId("default")
                    .providerName("vllm")
                    .modelName("local-weather")
                    .modelType(ModelType.LLM)
                    .credentials(Map.of("apiKey", "offline-only"))
                    .build());
            String id = apps.create(SaveAppRequest.builder()
                            .tenantId("default")
                            .name("Weather")
                            .appCode("weather")
                            .mode("chatflow")
                            .enableApi(true)
                            .build())
                    .getId();
            workflows.save(
                    id,
                    "default",
                    "Weather",
                    "chatflow",
                    JsonUtils.mapper()
                            .readTree(
                                    """
                    {"nodes":[{"id":"s","type":"START","data":{"variables":[]}},
                     {"id":"llm","type":"LLM","data":{"model":{"modelId":"%s"},
                     "systemPrompt":"published rules","userPrompt":"{{#s.query#}}"}},
                     {"id":"answer","type":"ANSWER","data":{"answer":"{{#llm.text#}}"}},
                     {"id":"end","type":"END","data":{}}],
                     "edges":[{"source":"s","target":"llm"},{"source":"llm","target":"answer"},{"source":"answer","target":"end"}]}
                    """
                                            .formatted(model.getId())));
            apps.bindPublishedWorkflow(
                    id, workflows.publishDraft(id, "v1", "demo-user").getId());
            String key = tokens.create(id, "default", "sdk", "app").getToken();
            var sdk = OpenAIOkHttpClient.builder()
                    .baseUrl("http://127.0.0.1:" + port + "/agent-start/v1")
                    .apiKey(key)
                    .maxRetries(0)
                    .build();
            var params = ChatCompletionCreateParams.builder()
                    .model("weather")
                    .addUserMessage("where")
                    .addAssistantMessage("Rome")
                    .addUserMessage("forecast")
                    .temperature(0.25)
                    .maxCompletionTokens(64)
                    .streamOptions(ChatCompletionStreamOptions.builder()
                            .includeUsage(true)
                            .build())
                    .build();
            try (var stream = sdk.chat().completions().createStreaming(params)) {
                var chunks = stream.stream().toList();
                assertThat(chunks.getLast().usage().orElseThrow().totalTokens()).isEqualTo(12);
                assertThat(chunks.getLast().choices()).isEmpty();
                assertThat(chunks.stream()
                                .flatMap(c -> c.choices().stream())
                                .flatMap(c -> c.delta().content().stream()))
                        .contains("sunny");
            } finally {
                sdk.close();
            }
            assertThat(requests).hasSize(1);
            var wire = JsonUtils.mapper().readTree(requests.getFirst());
            assertThat(wire.get("messages").findValuesAsText("content"))
                    .containsExactly("published rules", "where", "Rome", "forecast");
            assertThat(wire.path("temperature").asDouble()).isEqualTo(0.25);
            assertThat(wire.path("max_completion_tokens").asInt()).isEqualTo(64);
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
                var modelSpan = spans.stream()
                        .filter(s -> s.getName().equals("chat local-weather"))
                        .findFirst()
                        .orElse(null);
                assertThat(modelSpan).isNotNull();
                assertThat(modelSpan.getAttributesList())
                        .anyMatch(a -> a.getKey().equals("gen_ai.usage.input_tokens")
                                && a.getValue().getIntValue() == 10)
                        .anyMatch(a -> a.getKey().equals("gen_ai.request.temperature")
                                && a.getValue().getDoubleValue() == 0.25);
                assertThat(spans)
                        .anyMatch(s -> s.getSpanId().equals(modelSpan.getParentSpanId())
                                && s.getTraceId().equals(modelSpan.getTraceId())
                                && s.getAttributesList().stream()
                                        .anyMatch(a -> a.getKey().equals("agentstart.node_id")
                                                && a.getValue().getStringValue().equals("llm")));
                assertThat(modelSpan.toString())
                        .doesNotContain(
                                "forecast", "sunny", "published rules", "agentstart.extra", "agentstart.inputs");
                var copies = langsmith.stream()
                        .filter(s -> s.getTraceId().equals(modelSpan.getTraceId())
                                && s.getSpanId().equals(modelSpan.getSpanId()))
                        .toList();
                assertThat(copies).singleElement().satisfies(copy -> {
                    assertThat(copy.getParentSpanId()).isEqualTo(modelSpan.getParentSpanId());
                    assertThat(copy.toString())
                            .contains("langsmith.span.id")
                            .doesNotContain(
                                    "forecast", "sunny", "published rules", "agentstart.extra", "agentstart.inputs");
                });
                // Compare actual OTLP wire IDs against the monitoring endpoint backed by the embedded OTLP store.
                var trace = modelSpan.getTraceId().asReadOnlyByteBuffer();
                var idOnWire = new UUID(trace.getLong(), trace.getLong());
                var body = http.get()
                        .uri("/agent-start/apps/" + id + "/observability/traces/" + idOnWire)
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .returnResult()
                        .getResponseBody();
                var runs = JsonUtils.mapper().readTree(body).path("data");
                assertThat(runs.findValuesAsText("otel.trace_id"))
                        .containsOnly(
                                HexFormat.of().formatHex(modelSpan.getTraceId().toByteArray()));
                assertThat(runs.findValuesAsText("otel.span_id"))
                        .contains(HexFormat.of().formatHex(modelSpan.getSpanId().toByteArray()));
                assertThat(runs.toString()).contains("sunny", "forecast");
            });
            http.get()
                    .uri("/agent-start/apps/" + id + "/observability/delivery")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.data.querySource")
                    .isEqualTo("local")
                    .jsonPath("$.data.exporters[0].name")
                    .isEqualTo("local")
                    .jsonPath("$.data.exporters[1].name")
                    .isEqualTo("collector")
                    .jsonPath("$.data.exporters[2].name")
                    .isEqualTo("langsmith")
                    .jsonPath("$.data.exporters[0].sentSpans")
                    .exists()
                    .jsonPath("$.data.exporters[0].tracesEndpoint")
                    .doesNotExist()
                    .jsonPath("$.data.exporters[0].headers")
                    .doesNotExist();
        }
    }

    private void verifyTrace(String app) {
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            var runs = spans.stream()
                    .filter(s -> s.getAttributesList().stream()
                            .anyMatch(a -> a.getKey().equals("agentstart.app_id")
                                    && app.equals(a.getValue().getStringValue())))
                    .toList();
            var roots = runs.stream().filter(s -> s.getParentSpanId().isEmpty()).toList();
            assertThat(roots).hasSize(2);
            for (Span root : roots) {
                assertThat(root.getName()).startsWith("invoke_workflow");
                assertThat(runs)
                        .filteredOn(span -> span.getTraceId().equals(root.getTraceId())
                                && span.getParentSpanId().equals(root.getSpanId()))
                        .hasSize(2);
            }
            assertThat(runs.toString()).doesNotContain("offline reply");
        });
    }

    private void access(String app, boolean enabled) {
        http.put()
                .uri("/agent-start/apps/" + app + "/api-access")
                .bodyValue(Map.of("enableApi", enabled))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.enableApi")
                .isEqualTo(enabled);
    }

    @Test
    void documentsPublicAuthorizationAndWireTypes() throws Exception {
        var body = http.mutate()
                .responseTimeout(Duration.ofSeconds(30))
                .build()
                .get()
                .uri("/v3/api-docs")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBody();
        var doc = JsonUtils.mapper().readTree(body);
        assertThat(doc.path("servers").get(0).path("url").asText()).isEqualTo("/");
        var chat = doc.path("paths").path("/agent-start/v1/chat/completions").path("post");
        assertThat(chat.path("security").toString()).contains("applicationKey");
        assertThat(chat.path("parameters").toString()).doesNotContain("appId", "Authorization");
        assertThat(chat.path("responses").path("200").toString())
                .contains("OpenAIChatResponse", "text/event-stream", "[DONE]");
        assertThat(chat.path("responses").path("503").toString()).contains("OpenAIErrorResponse");
        var fields = doc.at("/components/schemas/PublicChatRequest/properties");
        assertThat(fields.at("/messages/items/properties/content/oneOf").size()).isEqualTo(2);
        assertThat(fields.at("/stop/oneOf").size()).isEqualTo(2);
        assertThat(fields.at("/temperature/maximum").asInt()).isEqualTo(2);
        assertThat(doc.path("components")
                        .path("schemas")
                        .path("PublicChatRequest")
                        .toString())
                .contains("messages", "max_completion_tokens")
                .doesNotContain("workflow_id", "human_input");
    }
}
