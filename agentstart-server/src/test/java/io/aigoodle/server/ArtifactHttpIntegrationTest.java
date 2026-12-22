package io.aigoodle.server;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.artifact.*;
import io.aigoodle.common.context.*;
import io.aigoodle.connector.*;
import io.aigoodle.plugin.*;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.*;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:artifacthttp;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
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
@Import({ArtifactHttpIntegrationTest.Storage.class, ArtifactHttpIntegrationTest.Consumer.class})
@AutoConfigureWebTestClient
class ArtifactHttpIntegrationTest {
    @Autowired
    WebTestClient client;

    @Autowired
    ArtifactService artifacts;

    @Autowired
    WorkflowEngine engine;

    @Autowired
    io.aigoodle.workflow.service.PersistentWorkflowRunner runner;

    @Autowired
    io.aigoodle.workflow.service.WorkflowCheckpointStore checkpoints;

    @Autowired
    ArchiveTestState state;

    static class ArchiveTestState {
        final java.util.concurrent.atomic.AtomicInteger generations = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger consumers = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.ConcurrentHashMap<String, byte[]> bytes =
                new java.util.concurrent.ConcurrentHashMap<>();
        volatile boolean failWrites;
        volatile boolean directUrls;
        volatile boolean storedUrls;
    }

    @TestConfiguration
    static class Storage {
        @Bean
        ArchiveTestState state() {
            return new ArchiveTestState();
        }

        @Bean
        ArtifactObjectStore objects(ArchiveTestState state) {
            return new ArtifactObjectStore() {
                public Stored put(String key, String mime, Path file) throws Exception {
                    if (state.failWrites) throw new java.io.IOException("Test storage unavailable");
                    state.bytes.put(key, Files.readAllBytes(file));
                    return state.storedUrls
                            ? new Stored(
                                    "test-private", key, Files.size(file), "custom", "https://storage.example/" + key)
                            : new Stored("test-private", key, Files.size(file));
                }

                public java.io.InputStream open(String bucket, String key, long offset, long length) {
                    return new java.io.ByteArrayInputStream(
                            java.util.Arrays.copyOfRange(state.bytes.get(key), (int) offset, (int) (offset + length)));
                }

                public String browserUrl(String bucket, String key, String filename, boolean download) {
                    return state.directUrls
                            ? "https://as-cos.igoodidea.com/" + key + "?q-signature=test&download=" + download
                            : null;
                }

                public String signedUrl(String bucket, String key, String filename, boolean download) {
                    return "https://objects.example/" + key + "?download=" + download;
                }
            };
        }

        @Bean
        Plugin artifactPlugin(ArchiveTestState state) {
            return new Plugin() {
                public PluginManifest manifest() {
                    return new PluginManifest(
                            "test.artifacts",
                            "1.0.0",
                            "Test artifacts",
                            "Test only",
                            null,
                            "test",
                            "{}",
                            Map.of(),
                            List.of(new ConnectorActionDefinition(
                                    "generate",
                                    "Generate",
                                    null,
                                    "{}",
                                    "{}",
                                    false,
                                    Duration.ofSeconds(5),
                                    ConnectorRiskLevel.READ,
                                    Map.of())),
                            List.of());
                }

                public PluginResult execute(PluginInvocation invocation, PluginContext context) {
                    state.generations.incrementAndGet();
                    return PluginResult.success(Map.of(
                            "images",
                            List.of(Map.of("url", "data:image/png;base64,aGVsbG8=")),
                            "videoUrl",
                            "data:video/mp4;base64,aGVsbG8=",
                            "files",
                            List.of(Map.of(
                                    "url",
                                    "data:text/plain;base64,aGVsbG8=",
                                    "filename",
                                    "report.md",
                                    "mimeType",
                                    "text/plain"))));
                }
            };
        }
    }

    @TestConfiguration
    static class Consumer {
        @Bean
        Plugin consumerPlugin(ArchiveTestState state) {
            return new Plugin() {
                public PluginManifest manifest() {
                    return new PluginManifest(
                            "test.consumer",
                            "1",
                            "Consumer",
                            "",
                            null,
                            "test",
                            "{}",
                            Map.of(),
                            List.of(new ConnectorActionDefinition(
                                    "accept",
                                    "Accept",
                                    null,
                                    "{}",
                                    "{}",
                                    true,
                                    Duration.ofSeconds(5),
                                    ConnectorRiskLevel.READ,
                                    Map.of())),
                            List.of());
                }

                public PluginResult execute(PluginInvocation invocation, PluginContext context) {
                    state.consumers.incrementAndGet();
                    assertThat(invocation.inputs().get("text")).isEqualTo("hello");
                    assertThat(invocation.inputs().get("imageUrl").toString()).startsWith("/agent-start/artifacts/");
                    assertThat(io.aigoodle.common.util.JsonUtils.toJson(invocation.inputs()))
                            .doesNotContain("data:image/", "objects.example");
                    return PluginResult.success(
                            Map.of("accepted", true, "file", invocation.inputs().get("file")));
                }
            };
        }
    }

    @Test
    void workflowPluginOutputsAreArchivedAndReadableThroughAuthenticatedHttp() {
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("generate", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "test.artifacts")
                .with("actionId", "generate"));
        graph.addNode(NodeDef.of("extract", NodeType.DOCUMENT_EXTRACTOR).with("contentRef", "generate.files[2]"));
        graph.addNode(NodeDef.of("consumer", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "test.consumer")
                .with("actionId", "accept")
                .with(
                        "inputs",
                        Map.of(
                                "file",
                                "{{#generate.files[0]#}}",
                                "imageUrl",
                                "{{#generate.imageUrl#}}",
                                "text",
                                "{{#extract.text#}}")));
        graph.addNode(NodeDef.of("end", NodeType.END)
                .with(
                        "outputs",
                        Map.of(
                                "files",
                                "{{#generate.files#}}",
                                "imageUrl",
                                "{{#generate.imageUrl#}}",
                                "consumer",
                                "{{#consumer.result.data#}}")));
        graph.addEdge(EdgeDef.of("start", "generate"));
        graph.addEdge(EdgeDef.of("generate", "extract"));
        graph.addEdge(EdgeDef.of("extract", "consumer"));
        graph.addEdge(EdgeDef.of("consumer", "end"));
        int generatedBefore = state.generations.get(), consumedBefore = state.consumers.get();
        UserContextHolder.set(
                CurrentUser.builder().tenantId("default").userId("demo-user").build());
        try {
            for (int i = 0; i < 2; i++) {
                var waiting = runner.start(
                        "default",
                        "artifact-test-flow",
                        "v1",
                        graph,
                        Map.of(),
                        "artifact-conversation",
                        WorkflowRunOptions.defaults());
                assertThat(waiting.getStatus()).isEqualTo(WorkflowRunStatus.WAITING);
                assertThat(state.consumers.get()).isEqualTo(consumedBefore + i);
                var checkpoint = checkpoints.require("default", waiting.getRunId());
                assertThat(checkpoint.getVariablePoolJson()).doesNotContain("data:image/", "data:video/");
                artifacts.transferDue();
                artifacts.transferDue();
                var completed = runner.wakeSleep(checkpoints.require("default", waiting.getRunId()));
                assertThat(completed.isSuccess()).as(completed.getError()).isTrue();
                assertThat(completed.output("files")).isInstanceOf(List.class);
                assertThat(completed.output("consumer")).isInstanceOf(Map.class);
                String serialized = io.aigoodle.common.util.JsonUtils.toJson(completed.getOutputs());
                assertThat(serialized)
                        .contains("artifactId", "/agent-start/artifacts/")
                        .doesNotContain("data:image/", "data:video/", "objects.example");
                assertThat(completed.answer()).startsWith("{");
            }
        } finally {
            UserContextHolder.clear();
        }
        assertThat(state.generations.get() - generatedBefore).isEqualTo(2);
        assertThat(state.consumers.get() - consumedBefore).isEqualTo(2);
        var rows = artifacts.list("default", "demo-user", 100, 0).stream()
                .filter(a -> a.conversationId().equals("artifact-conversation"))
                .toList();
        assertThat(rows).hasSize(6).allMatch(a -> a.conversationId().equals("artifact-conversation"));
        assertThat(rows).extracting(Artifact::kind).contains("image", "video", "document");
        artifacts.transferDue();
        artifacts.transferDue();
        client.get()
                .uri("/agent-start/artifacts")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .jsonPath("$.data[?(@.conversationId == 'artifact-conversation')]")
                .value(value -> assertThat((List<?>) value).hasSize(6))
                .jsonPath("$.data[0].status")
                .isEqualTo("READY")
                .jsonPath("$.data[0].source_url")
                .doesNotExist()
                .jsonPath("$.data[0].bucket")
                .doesNotExist();
        client.get()
                .uri("/agent-start/artifacts/" + rows.getFirst().id() + "/url?download=true")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.url")
                .value(value -> assertThat(value.toString())
                        .startsWith("/agent-start/artifacts/")
                        .contains("/content?ticket="));
        client.get()
                .uri("/agent-start/artifacts/" + rows.getFirst().id())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.conversationId")
                .isEqualTo("artifact-conversation");
    }

    @Test
    void imageAndVideoAccessResponsesUseTheCustomCosDomain() {
        var ids = new java.util.ArrayList<String>();
        for (String mime : List.of("image/png", "video/mp4")) {
            var file = artifacts.register(
                    "default",
                    "demo-user",
                    "cos-access-test",
                    "cos-access-" + mime,
                    "run",
                    "node",
                    "cos-access",
                    "0",
                    "COS media",
                    mime.startsWith("image") ? "image.png" : "video.mp4",
                    mime,
                    "data:" + mime + ";base64,aGVsbG8=");
            ids.add(file.id());
        }
        artifacts.transferDue();
        state.directUrls = true;
        try {
            for (String id : ids) {
                for (boolean download : List.of(false, true)) {
                    client.get()
                            .uri("/agent-start/artifacts/" + id + "/url?download=" + download)
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody()
                            .jsonPath("$.data.url")
                            .value(value -> assertThat(value.toString())
                                    .startsWith("https://as-cos.igoodidea.com/artifacts/unassigned/")
                                    .contains("q-signature=test", "download=" + download)
                                    .doesNotContain("/chatapi/"));
                }
                assertThat(artifacts.file("default", "demo-user", id).url()).startsWith("/agent-start/artifacts/");
            }
        } finally {
            state.directUrls = false;
        }
    }

    @Test
    void enterpriseFileApiUsesAuthenticatedOwner() {
        client.post()
                .uri("/agent-start/artifacts")
                .bodyValue(Map.of(
                        "conversationId",
                        "enterprise-conversation",
                        "executionId",
                        "enterprise-export",
                        "source",
                        "erp",
                        "slot",
                        "0",
                        "filename",
                        "report.xlsx",
                        "mimeType",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "url",
                        "data:application/octet-stream;base64,aGVsbG8="))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.kind")
                .isEqualTo("spreadsheet")
                .jsonPath("$.data.status")
                .isEqualTo("PENDING");
        assertThat(artifacts.list("default", "demo-user", 100, 0))
                .anyMatch(a -> a.conversationId().equals("enterprise-conversation"));
        assertThat(artifacts.list("other", "demo-user", 100, 0)).isEmpty();
    }

    @Test
    void acceptsBase64ArtifactsLargerThanDefaultCodecBuffer() {
        String content = java.util.Base64.getEncoder().encodeToString(new byte[300_000]);
        client.post()
                .uri("/agent-start/artifacts")
                .bodyValue(Map.of(
                        "conversationId",
                        "large-upload-conversation",
                        "executionId",
                        "large-upload-execution",
                        "source",
                        "acceptance",
                        "slot",
                        "0",
                        "filename",
                        "large.bin",
                        "mimeType",
                        "application/octet-stream",
                        "url",
                        "data:application/octet-stream;base64," + content))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.status")
                .isEqualTo("PENDING");
    }

    @Test
    void ownContentEndpointStreamsBytesAndEnforcesTicketsAndRanges() {
        var file = artifacts.register(
                "default",
                "demo-user",
                "proxy-test",
                "proxy-test",
                "r",
                "n",
                "test",
                "0",
                "Proxy",
                "clip.mp4",
                "video/mp4",
                "data:video/mp4;base64,aGVsbG8=");
        artifacts.transferDue();
        artifacts.transferDue();
        String content = artifacts.accessUrl("default", "demo-user", file.id(), false);
        client.get()
                .uri(content)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Content-Type", "video/mp4")
                .expectBody(byte[].class)
                .isEqualTo("hello".getBytes());
        client.get()
                .uri(content)
                .header("Range", "bytes=0-1")
                .exchange()
                .expectStatus()
                .isEqualTo(206)
                .expectHeader()
                .valueEquals("Content-Range", "bytes 0-1/5")
                .expectBody(byte[].class)
                .isEqualTo("he".getBytes());
        client.get()
                .uri(content)
                .header("Range", "bytes=100-200")
                .exchange()
                .expectStatus()
                .isEqualTo(416);
        client.get()
                .uri("/agent-start/artifacts/" + file.id() + "/content?ticket=forged")
                .exchange()
                .expectStatus()
                .isForbidden();
        assertThat(artifacts.file("default", "demo-user", file.id()).url())
                .doesNotContain("ticket=", "objects.example");
    }

    @Autowired
    io.aigoodle.plugin.runtime.PluginConnectorProvider pluginProvider;

    @Autowired
    java.util.List<Plugin> installedPlugins;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void pluginResultsPublishStoredObjectUrlsOnlyAfterTransfer() {
        String execution = "stored-object-result-" + UUID.randomUUID();
        String appId = UUID.randomUUID().toString();
        jdbc.update(
                "INSERT INTO goodle_apps(id,tenant_id,app_code,name) VALUES(?,?,?,?)",
                appId,
                "default",
                "artifact-layout-smoke",
                "Storage layout test");
        var request = new io.aigoodle.connector.execution.ConnectorExecutionRequest(
                new ConnectorKey("plugin", "test.artifacts"),
                "generate",
                null,
                null,
                Map.of("prompt", "stored result"),
                new io.aigoodle.connector.execution.ConnectorExecutionContext(
                        execution,
                        "default",
                        "demo-user",
                        null,
                        null,
                        execution,
                        "generate",
                        Map.of("conversationId", execution, "appId", appId)));
        int before = state.generations.get();
        var waiting = pluginProvider.execute(request);
        assertThat(waiting.metadata()).containsEntry("phase", "STORING");
        state.storedUrls = true;
        try {
            artifacts.transferDue();
        } finally {
            state.storedUrls = false;
        }
        var completed = pluginProvider.execute(request);
        assertThat(completed.success()).isTrue();
        var data = (Map<String, Object>) completed.data();
        assertThat(data).containsOnlyKeys("text", "files");
        assertThat(completed.metadata()).containsEntry("artifactContractVersion", 3);
        for (var item : (List<Map<String, Object>>) data.get("files")) {
            assertThat(item).containsOnlyKeys("artifactId", "kind", "url");
            String id = (String) item.get("artifactId"), url = (String) item.get("url");
            assertThat(url)
                    .endsWith(
                            switch (item.get("kind").toString()) {
                                case "image" -> ".png";
                                case "video" -> ".mp4";
                                default -> ".md";
                            });
            assertThat(jdbc.queryForObject("SELECT app_code FROM generated_artifact WHERE id=?", String.class, id))
                    .isEqualTo("artifact-layout-smoke");
            assertThat(url)
                    .isEqualTo(jdbc.queryForObject(
                            "SELECT object_url FROM generated_artifact WHERE id=?", String.class, id));
            client.get()
                    .uri(builder -> builder.path("/agent-start/artifacts/resolve")
                            .queryParam("url", url)
                            .build())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.data.artifactId")
                    .isEqualTo(id);
        }
        assertThat(io.aigoodle.common.util.JsonUtils.toJson(data))
                .doesNotContain("data:image/", "data:video/", "/content?ticket=");
        assertThat(state.generations.get() - before).isEqualTo(1);
        assertThat(io.aigoodle.common.util.JsonUtils.toJson(
                        pluginProvider.execute(request).data()))
                .isEqualTo(io.aigoodle.common.util.JsonUtils.toJson(completed.data()));
    }

    @Test
    void storageFailureAndHostRestartReuseTheGeneratedResult() {
        String execution = "recover-" + UUID.randomUUID();
        var request = new io.aigoodle.connector.execution.ConnectorExecutionRequest(
                new ConnectorKey("plugin", "test.artifacts"),
                "generate",
                null,
                null,
                Map.of("prompt", "same generation"),
                new io.aigoodle.connector.execution.ConnectorExecutionContext(
                        execution,
                        "default",
                        "demo-user",
                        null,
                        null,
                        execution,
                        "generate",
                        Map.of("conversationId", "recover-conversation")));
        int before = state.generations.get();
        var waiting = pluginProvider.execute(request);
        assertThat(waiting.metadata()).containsKey("pluginTask");
        var ids = (List<String>) waiting.metadata().get("artifactIds");
        state.failWrites = true;
        try {
            for (int attempt = 0; attempt < 5; attempt++) {
                jdbc.update("UPDATE generated_artifact SET next_attempt=0 WHERE execution_id=?", execution);
                artifacts.transferDue();
            }
        } finally {
            state.failWrites = false;
        }
        var plugin = installedPlugins.stream()
                .filter(p -> p.manifest().id().equals("test.artifacts"))
                .findFirst()
                .orElseThrow();
        var restarted = new io.aigoodle.plugin.runtime.PluginConnectorProvider(
                List.of(plugin),
                r -> {
                    throw new AssertionError(
                            "Storage recovery must not resolve or resubmit the original provider invocation");
                },
                new io.aigoodle.plugin.host.PluginHostFactory(List.of(), Map.of()));
        restarted.setArtifactService(artifacts);
        assertThat(restarted.execute(request).error().code()).isEqualTo("artifact_storage_failed");
        for (var id : ids) artifacts.retry("default", "demo-user", id);
        artifacts.transferDue();
        artifacts.transferDue();
        var completed = restarted.execute(request);
        assertThat(completed.success()).isTrue();
        assertThat(io.aigoodle.common.util.JsonUtils.toJson(completed.data()))
                .contains("artifactId", "/agent-start/artifacts/")
                .doesNotContain("data:image/", "data:video/");
        assertThat(state.generations.get() - before).isEqualTo(1);
        assertThat(io.aigoodle.common.util.JsonUtils.toJson(
                        restarted.execute(request).data()))
                .isEqualTo(io.aigoodle.common.util.JsonUtils.toJson(completed.data()));
    }

    @Test
    void confirmedGenerationCanRecoverAnInterruptedNonIdempotentNode() {
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("generate", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "test.artifacts")
                .with("actionId", "generate"));
        graph.addNode(NodeDef.of("end", NodeType.END).with("outputs", Map.of("files", "{{#generate.files#}}")));
        graph.addEdge(EdgeDef.of("start", "generate"));
        graph.addEdge(EdgeDef.of("generate", "end"));
        int before = state.generations.get();
        WorkflowRunResult waiting;
        UserContextHolder.set(
                CurrentUser.builder().tenantId("default").userId("demo-user").build());
        try {
            waiting = runner.start(
                    "default",
                    "interrupted-generation",
                    "v1",
                    graph,
                    Map.of(),
                    "interrupted-generation-conversation",
                    WorkflowRunOptions.defaults());
        } finally {
            UserContextHolder.clear();
        }
        assertThat(waiting.getStatus()).isEqualTo(WorkflowRunStatus.WAITING);
        artifacts.transferDue();
        artifacts.transferDue();
        var checkpoint = checkpoints.require("default", waiting.getRunId());
        var pool = io.aigoodle.common.util.JsonUtils.parseMap(checkpoint.getVariablePoolJson());
        pool.remove("generate");
        jdbc.update(
                "UPDATE goodle_workflow_checkpoints SET status='PAUSED',variable_pool_json=?,resume_node_id=NULL WHERE run_id=?",
                io.aigoodle.common.util.JsonUtils.toJson(pool),
                waiting.getRunId());
        jdbc.update(
                "UPDATE goodle_workflow_run_nodes SET status='RUNNING',resumable=false WHERE run_id=? AND node_id='generate'",
                waiting.getRunId());
        var resumed = runner.resume("default", waiting.getRunId(), WorkflowRunOptions.defaults());
        assertThat(resumed.isSuccess()).as(resumed.getError()).isTrue();
        assertThat(state.generations.get() - before).isEqualTo(1);
        assertThat(resumed.output("files")).isInstanceOf(List.class);
    }
}
