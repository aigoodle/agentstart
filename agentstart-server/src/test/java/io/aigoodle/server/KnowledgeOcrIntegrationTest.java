package io.aigoodle.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.connection.ConnectorConnectionService;
import io.aigoodle.connector.connection.ConnectorConnectionService.SaveConnectionRequest;
import io.aigoodle.connector.installation.ConnectorInstallationService;
import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.service.CreateDatasetRequest;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelRegistration;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.server.support.FakeEmbeddingProvider;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:kbocr;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.connector.encryption-secret=isolated-connector-test",
            "spring-agent.model.encryption-secret=isolated-ocr-test",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/ocr-integration-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false"
        })
@Import(FakeEmbeddingProvider.class)
@AutoConfigureWebTestClient
class KnowledgeOcrIntegrationTest {
    private static HttpServer server;
    private static String endpoint;
    private static final AtomicInteger calls = new AtomicInteger();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ocr", exchange -> {
            try (exchange) {
                var request = JsonUtils.readTree(
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                assertThat(request.path("mimeType").asText()).isEqualTo("image/png");
                assertThat(request.path("imageBase64").asText()).isNotBlank();
                calls.incrementAndGet();
                byte[] data = "{\"text\":\"serial alpha telescope\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/ocr";
        registry.add("spring-agent.plugin.ocr.allowed-endpoints", () -> endpoint);
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
    }

    @Autowired
    WebTestClient client;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    ConnectorInstallationService installations;

    @Autowired
    ConnectorConnectionService connections;

    @Autowired
    ModelService models;

    @Autowired
    DatasetService datasets;

    @Autowired
    KnowledgeService knowledge;

    @Test
    void multipartUsesDefaultConnectionAndCachesRecognitionAcrossReparse() {
        var install = installations.synchronize("default").stream()
                .filter(i -> "vision.ocr".equals(i.connectorId()))
                .findFirst()
                .orElseThrow();
        var local = connections.save(new SaveConnectionRequest(
                null, "default", install.id(), "localhost", null, Map.of("endpoint", endpoint)));
        connections.save(
                new SaveConnectionRequest(null, "default", install.id(), "second", null, Map.of("endpoint", endpoint)));
        var embedding = models.register(ModelRegistration.builder()
                .tenantId("default")
                .providerName("fake")
                .modelName("hash-embed")
                .modelType(ModelType.TEXT_EMBEDDING)
                .credentials(Map.of("dimensions", 128))
                .build());
        var dataset = datasets.create(CreateDatasetRequest.builder()
                .tenantId("default")
                .name("invoices")
                .embeddingModelId(embedding.getId())
                .build());
        var file = Base64.getDecoder()
                .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
        var rule = new ProcessRule();
        rule.setOcrEnabled(true);
        assertThat(knowledge.previewChunks(file, "photo.png", rule, 10).totalChunks())
                .isZero();
        var ambiguous = knowledge.addFile("default", dataset.getId(), "photo.png", file, rule);
        assertThat(ambiguous.getStatus().name()).isEqualTo("FAILED");
        assertThat(ambiguous.getErrorMessage()).contains("默认");
        knowledge.deleteDocument("default", dataset.getId(), ambiguous.getId());
        assertThat(calls).hasValue(0);
        connections.setDefault(local.id(), "default");
        var form = new MultipartBodyBuilder();
        form.part("file", new ByteArrayResource(file)).filename("photo.png");
        form.part("rule", JsonUtils.toJson(rule));
        client.post()
                .uri("/agent-start/datasets/" + dataset.getId() + "/documents/upload")
                .bodyValue(form.build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .jsonPath("$.data.status")
                .isEqualTo("COMPLETED")
                .jsonPath("$.data.sourceDataBase64")
                .doesNotExist()
                .jsonPath("$.data.parsedDocumentJson")
                .doesNotExist();
        var doc = knowledge.listDocuments("default", dataset.getId()).getFirst();
        assertThat(datasets.documentRule(dataset, doc).isOcrEnabled()).isTrue();
        assertThat(datasets.processRule(dataset).isOcrEnabled()).isFalse();
        knowledge.reparseDocument("default", dataset.getId(), doc.getId());
        knowledge.reindexDocument("default", dataset.getId(), doc.getId());
        assertThat(calls).hasValue(1);
        assertThat(knowledge.retrieve("default", dataset.getId(), "telescope")).isNotEmpty();
        installations.setEnabled(install.id(), "default", false);
        assertThat(knowledge
                        .addFile("default", dataset.getId(), "blocked.png", file, rule)
                        .getStatus()
                        .name())
                .isEqualTo("FAILED");
        assertThat(calls).hasValue(1);
        jdbc.update(
                "INSERT INTO goodle_workflows (id,tenant_id,name,graph) VALUES (?,?,?,?)",
                "test-ocr-link",
                "default",
                "OCR flow",
                JsonUtils.toJson(Map.of("datasetIds", java.util.List.of(dataset.getId()))));
        assertThatThrownBy(() -> datasets.delete("default", dataset.getId())).hasMessageContaining("OCR flow");
        assertThat(knowledge.retrieve("default", dataset.getId(), "telescope")).isNotEmpty();
        jdbc.update("DELETE FROM goodle_workflows WHERE tenant_id=? AND id=?", "default", "test-ocr-link");
        datasets.delete("default", dataset.getId());
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM goodle_embeddings WHERE tenant_id=? AND dataset_id=?",
                        Integer.class,
                        "default",
                        dataset.getId()))
                .isZero();
        assertThat(datasets.get("default", dataset.getId())).isNull();
    }
}
