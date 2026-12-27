package io.aigoodle.server;

import static org.assertj.core.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.artifact.*;
import io.aigoodle.common.context.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelRegistration;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.tool.execution.ToolExecutionContext;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:audioworkflow;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=artifact-integration-test-secret",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/artifact-http-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false",
            "spring-agent.artifacts.transfer-delay-ms=600000"
        })
@Import(ArtifactHttpIntegrationTest.Storage.class)
@AutoConfigureWebTestClient
class AudioWorkflowIntegrationTest {
    @Autowired
    WebTestClient client;

    @Autowired
    ArtifactService artifacts;

    @Autowired
    WorkflowEngine engine;

    @Autowired
    ToolRegistry tools;

    @Autowired
    ModelService models;

    private static final String TRANSCRIBE = "connector__plugin__media_audio__transcribe";
    private static final String TEXT = "转写内容";
    private static final byte[] WAV =
            Base64.getDecoder().decode("UklGRiYAAABXQVZFZm10IBAAAAABAAEAgD4AAAB9AAACABAAZGF0YQIAAAAAAA==");

    @Test
    void speechRoundTripThroughWorkflowAndAgent() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var spoken = new AtomicReference<String>();
        var heard = new AtomicReference<String>();
        server.createContext("/v1/audio/", exchange -> {
            try (exchange) {
                boolean synthesis = exchange.getRequestURI().getPath().equals("/v1/audio/speech");
                var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                (synthesis ? spoken : heard).set(body);
                byte[] reply =
                        synthesis ? WAV : JsonUtils.toJson(Map.of("text", TEXT)).getBytes(StandardCharsets.UTF_8);
                int status =
                        "Bearer test-only".equals(exchange.getRequestHeaders().getFirst("Authorization")) ? 200 : 401;
                exchange.sendResponseHeaders(status, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        server.start();
        UserContextHolder.set(
                CurrentUser.builder().tenantId("default").userId("demo-user").build());
        try {
            register(server, "local-tts", ModelType.TTS);
            register(server, "local-transcribe", ModelType.SPEECH2TEXT);
            runWorkflow();
            assertThat(spoken.get()).contains("local-tts", "你好", "alloy", "wav");
            assertThat(heard.get()).contains("local-transcribe", "audio.wav", "name=\"language\"\r\n\r\nzh");

            byte[] uploaded = client.post()
                    .uri("/agent-start/audio-files")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .bodyValue(WAV)
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.data.kind")
                    .isEqualTo("audio")
                    .returnResult()
                    .getResponseBody();
            String id = JsonUtils.readTree(new String(uploaded, StandardCharsets.UTF_8))
                    .at("/data/artifactId")
                    .asText();
            heard.set(null);
            var args = Map.<String, Object>of("audio", id, "export", "none");
            assertThatThrownBy(() -> tools.execute(TRANSCRIBE, args, identity("other-user")))
                    .isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> tools.execute(
                            TRANSCRIBE, Map.of("audio", "https://example.org/x.wav"), identity("demo-user")))
                    .isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> tools.execute(
                            TRANSCRIBE,
                            Map.of("audio", id, "model", Map.of("apiKey", "untrusted")),
                            identity("demo-user")))
                    .isInstanceOf(RuntimeException.class);
            assertThat(heard.get()).isNull();
            var result = tools.execute(TRANSCRIBE, args, identity("demo-user"));
            assertThat(result).isEqualTo(Map.of("text", TEXT, "files", List.of()));
            assertThat(heard.get()).contains("audio.wav").doesNotContain("name=\"language\"");
        } finally {
            UserContextHolder.clear();
            server.stop(0);
        }
    }

    private void runWorkflow() throws Exception {
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(audio("say", "synthesize", Map.of("text", "你好")));
        graph.addNode(audio(
                "hear",
                "transcribe",
                Map.of(
                        "audio",
                        "{{#say.files#}}",
                        "language",
                        "zh-CN",
                        "model",
                        Map.of("providerName", "openai-compatible", "modelName", "local-transcribe"))));
        graph.addNode(NodeDef.of("end", NodeType.END)
                .with("outputs", Map.of("files", "{{#hear.files#}}", "text", "{{#hear.result.data.text#}}")));
        graph.addEdge(EdgeDef.of("start", "say"));
        graph.addEdge(EdgeDef.of("say", "hear"));
        graph.addEdge(EdgeDef.of("hear", "end"));
        var run = engine.run(graph, Map.of(), "audio-test", null, null, "default", WorkflowRunOptions.defaults());
        assertThat(run.isSuccess()).as(run.getError()).isTrue();
        assertThat(run.output("text")).isEqualTo(TEXT);
        var entry = (Map<?, ?>) ((List<?>) run.output("files")).getFirst();
        String id = (String) entry.get("artifactId");
        var artifact = artifacts.get("default", "demo-user", id);
        assertThat(artifact.filename()).isEqualTo("transcript.txt");
        try (var stream = artifacts.open("default", "demo-user", id, 0, artifact.byteSize())) {
            assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo(TEXT);
        }
        byte[] result = client.get()
                .uri("/agent-start/artifacts/" + id + "/url?download=true")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.url")
                .isNotEmpty()
                .returnResult()
                .getResponseBody();
        String signedPath = JsonUtils.readTree(new String(result, StandardCharsets.UTF_8))
                .at("/data/url")
                .asText();
        byte[] downloaded = client.get()
                .uri(signedPath)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBody();
        assertThat(downloaded).isEqualTo(TEXT.getBytes(StandardCharsets.UTF_8));
    }

    private NodeDef audio(String id, String action, Map<String, Object> inputs) {
        return NodeDef.of(id, NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.audio")
                .with("actionId", action)
                .with("inputs", inputs);
    }

    private void register(HttpServer server, String name, ModelType type) {
        models.register(ModelRegistration.builder()
                .tenantId("default")
                .providerName("openai-compatible")
                .modelName(name)
                .modelType(type)
                .asDefault(true)
                .credentials(Map.of(
                        "apiKey",
                        "test-only",
                        "baseUrl",
                        "http://127.0.0.1:" + server.getAddress().getPort()))
                .build());
    }

    private ToolExecutionContext identity(String user) {
        return new ToolExecutionContext(UUID.randomUUID().toString(), "default", user, "audio-test", Map.of());
    }
}
