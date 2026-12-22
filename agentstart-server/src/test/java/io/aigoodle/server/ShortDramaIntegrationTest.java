package io.aigoodle.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.agent.service.SaveAppRequest;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ProviderCredentialService;
import io.aigoodle.model.service.ProviderDefinitionSeeder;
import io.aigoodle.model.service.ProviderModelSettingsService;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.engine.WorkflowRunOptions;
import io.aigoodle.workflow.engine.WorkflowRunStatus;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.service.PersistentWorkflowRunner;
import io.aigoodle.workflow.service.WorkflowCheckpointStore;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:dramatest;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=dramatest-integration-test-secret",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/dramatest-http-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false",
            "spring-agent.artifacts.transfer-delay-ms=600000"
        })
@Import(ArtifactHttpIntegrationTest.Storage.class)
@AutoConfigureWebTestClient
class ShortDramaIntegrationTest {
    @Autowired
    WebTestClient client;

    @Autowired
    WorkflowEngine engine;

    @Autowired
    ArtifactService artifacts;

    @Test
    void routesWritingAndStillsToTheLocalProvider(
            @Autowired AppService apps,
            @Autowired PersistentWorkflowRunner runner,
            @Autowired WorkflowCheckpointStore checkpoints,
            @Autowired ProviderDefinitionSeeder catalog,
            @Autowired ProviderCredentialService credentials,
            @Autowired ProviderModelSettingsService settings) throws Exception {
        var graph =
                JsonUtils.parse(Files.readString(Path.of("../docs/short-drama-workflow.json")), WorkflowGraph.class);
        var requests = new CopyOnWriteArrayList<Map<String, Object>>();
        var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(512, 768, BufferedImage.TYPE_INT_RGB), "png", png);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/", exchange -> {
            try (exchange) {
                if (!"Bearer offline".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                var request = JsonUtils.parseMap(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                requests.add(request);
                String response;
                if ("/v1/chat/completions".equals(exchange.getRequestURI().getPath())) {
                    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                    response = "data: {\"id\":\"local\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"{}\"}}]}\n\ndata: [DONE]\n\n";
                } else if ("/v1/images/generations".equals(exchange.getRequestURI().getPath())) {
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    response = JsonUtils.toJson(Map.of("data", List.of(Map.of("b64_json",
                            Base64.getEncoder().encodeToString(png.toByteArray())))));
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                var bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        UserContextHolder.set(
                CurrentUser.builder().tenantId("default").userId("demo-user").build());
        try {
            catalog.seedProvider("vllm");
            credentials.upsertPrimary("default", "vllm", Map.of(
                    "apiKey", "offline", "baseUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"));
            settings.setEnabled("default", "vllm", "qwen3-vl-8b", ModelType.LLM, true);
            settings.setEnabled("default", "vllm", "z-image-turbo", ModelType.IMAGE, true);
            for (String operation : List.of("PLAN", "EPISODES", "BOARD")) {
                var result = engine.run(
                        graph, Map.of("query", "林夏开灯", "parameters", Map.of("operation", operation)), "drama-" + operation);
                assertThat(result.isSuccess()).as(result.getError()).isTrue();
                assertThat(result.output("answer")).isEqualTo("{}");
                var request = requests.getLast();
                assertThat(request).containsEntry("model", "qwen3-vl-8b")
                        .containsEntry("response_format", Map.of("type", "json_object"));
                assertThat(((Number) request.get("max_tokens")).intValue()).isBetween(2048, 3584);
                assertThat(request.get("messages").toString()).contains("林夏开灯");
            }
            var app = apps.create(SaveAppRequest.builder()
                    .tenantId("default").name("短剧工坊").mode("chatflow").appCode("short-drama").build());
            var pending = runner.start("default", "drama", "v1", graph,
                    Map.of("query", "林夏开灯", "parameters", Map.of("operation", "FRAME", "size", "512x768")),
                    "drama-FRAME", WorkflowRunOptions.defaults().withAppId(app.getId()));
            assertThat(pending.getStatus()).as(pending.getError()).isEqualTo(WorkflowRunStatus.WAITING);
            assertThat(pending.getWaitingNodeId()).isEqualTo("frame");
            artifacts.transferDue();
            var image = runner.wakeSleep(checkpoints.require("default", pending.getRunId()));
            assertThat(image.isSuccess()).as(image.getError()).isTrue();
            assertThat(requests).hasSize(4);
            assertThat(requests.getLast()).containsEntry("model", "z-image-turbo").containsEntry("size", "512x768");
            var answer = (Map<?, ?>) image.output("answer");
            var file = (Map<?, ?>) ((List<?>) answer.get("files")).getFirst();
            assertThat(file.get("kind")).isEqualTo("image");
            assertThat(file.get("artifactId")).isNotNull();
            var saved = artifacts.file("default", "demo-user", file.get("artifactId").toString());
            assertThat(saved.status()).isEqualTo("READY");
            assertThat(saved.mimeType()).isEqualTo("image/png");
        } finally {
            UserContextHolder.clear();
            server.stop(0);
        }
    }

    @Test
    void checksFileTypeAndArchivesVideo() {
        byte[] header = java.util.HexFormat.of().parseHex("000000186674797069736f6d00000200");
        client.post()
                .uri("/agent-start/short-drama/media?filename=wrong.png")
                .header("Content-Type", "image/png")
                .bodyValue(header)
                .exchange()
                .expectStatus()
                .isBadRequest();
        client.post()
                .uri("/agent-start/short-drama/media?filename=original.mp4")
                .header("Content-Type", "video/mp4")
                .bodyValue(header)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.kind")
                .isEqualTo("video")
                .jsonPath("$.data.status")
                .isEqualTo("READY");
    }

    @Test
    void composesWithRealGraphAndNoGenerationService() throws Exception {
        var ffmpeg = System.getenv("DIGITAL_HUMAN_FFMPEG");
        Assumptions.assumeTrue(
                ffmpeg != null
                        ? Files.isExecutable(Path.of(ffmpeg))
                        : Files.isExecutable(Path.of(".local/bin/ffmpeg")));
        var graph =
                JsonUtils.parse(Files.readString(Path.of("../docs/short-drama-workflow.json")), WorkflowGraph.class);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(160, 128, 1), "png", bytes);
        var response = client.post()
                .uri("/agent-start/short-drama/media?filename=shot.png")
                .header("Content-Type", "image/png")
                .bodyValue(bytes.toByteArray())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBody();
        var data = (Map<?, ?>) JsonUtils.parse(new String(response, StandardCharsets.UTF_8), Map.class)
                .get("data");
        var clip = Map.of("artifactId", data.get("artifactId"), "duration", 1, "subtitle", "测试字幕");
        var timeline = Map.of("title", "短剧测试", "ratio", "1:1", "muted", true, "clips", List.of(clip));
        UserContextHolder.set(
                CurrentUser.builder().tenantId("default").userId("demo-user").build());
        try {
            var result = engine.run(
                    graph,
                    Map.of("query", "合成本集", "parameters", Map.of("operation", "COMPOSE", "timeline", timeline)),
                    "drama");
            assertThat(result.isSuccess()).as(result.getError()).isTrue();
            assertThat(result.getSteps())
                    .extracting(StepRecord::getNodeId)
                    .containsExactly("start", "step", "compose", "composeEnd");
            var answer = (Map<?, ?>) result.output("answer");
            var file = (Map<?, ?>) ((List<?>) answer.get("files")).getFirst();
            var movie = artifacts.file(
                    "default", "demo-user", file.get("artifactId").toString());
            assertThat(movie.mimeType()).isEqualTo("video/mp4");
            assertThat(movie.status()).isEqualTo("READY");
        } finally {
            UserContextHolder.clear();
        }
    }
}
