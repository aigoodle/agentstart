package io.aigoodle.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aigoodle.agent.eval.AgentEvaluationRunner;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.service.ModelRegistration;
import io.aigoodle.server.support.FakeEmbeddingProvider;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:servermigration;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=server-integration-test-secret",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/server-trace-test-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false",
            "spring-agent.web.max-upload-size=128B"
        })
@Import(ServerStartupIntegrationTest.TestModels.class)
@AutoConfigureWebTestClient
class ServerStartupIntegrationTest {
    @Autowired
    private WebTestClient client;

    @Autowired
    private JsonMapper httpMapper;

    @Autowired
    private io.aigoodle.agent.runtime.AgentRuntimeRegistry runtimes;

    @Autowired
    private io.aigoodle.runtime.agentscope.AgentScopeAgentFactory agentScopeFactory;

    @Autowired
    private io.aigoodle.workflow.engine.NodeExecutorRegistry nodeExecutors;

    @Autowired
    private io.aigoodle.tool.ToolRegistry tools;

    @Autowired
    private io.aigoodle.telemetry.api.ObservationQueryService observationQueries;

    @Autowired
    private io.aigoodle.workflow.engine.WorkflowEngine observedWorkflowEngine;

    @Test
    void workflowProducesQueryableUnifiedTraceWithActualAnswerInput() {
        var graph = new io.aigoodle.workflow.graph.WorkflowGraph();
        graph.addNode(io.aigoodle.workflow.graph.NodeDef.of("start", io.aigoodle.workflow.graph.NodeType.START));
        graph.addNode(io.aigoodle.workflow.graph.NodeDef.of("answer", io.aigoodle.workflow.graph.NodeType.ANSWER)
                .with("answer", "Hello {{#start.name#}}"));
        graph.addNode(io.aigoodle.workflow.graph.NodeDef.of("end", io.aigoodle.workflow.graph.NodeType.END));
        graph.addEdge(io.aigoodle.workflow.graph.EdgeDef.of("start", "answer"));
        graph.addEdge(io.aigoodle.workflow.graph.EdgeDef.of("answer", "end"));
        var result = observedWorkflowEngine.run(
                graph,
                Map.of("name", "Alice", "password", "hidden"),
                null,
                null,
                null,
                "default",
                io.aigoodle.workflow.engine.WorkflowRunOptions.defaults().withAppId("trace-app"));
        assertTrue(result.isSuccess(), result.getError());
        assertNotNull(result.getTraceId());
        org.awaitility.Awaitility.await()
                .atMost(java.time.Duration.ofSeconds(5))
                .until(() -> {
                    var observed = observationQueries.trace("default", java.util.UUID.fromString(result.getTraceId()));
                    return observed.size() == 4 && observed.stream().allMatch(run -> run.endTime() != null);
                });
        var trace = observationQueries.trace("default", java.util.UUID.fromString(result.getTraceId()));
        assertEquals(4, trace.size());
        assertTrue(trace.stream().allMatch(run -> run.endTime() != null));
        var answer = trace.stream()
                .filter(run -> "answer".equals(run.metadata().get("node_id")))
                .findFirst()
                .orElseThrow();
        assertEquals("Hello Alice", answer.inputs().get("answer"));
        assertTrue(!answer.inputs().containsKey("variables"));
        assertEquals(
                1,
                observationQueries
                        .query(new io.aigoodle.telemetry.api.RunQuery(
                                "default", "trace-app", null, null, null, true, 20, 0))
                        .total());
        assertTrue(observationQueries
                .trace("other", java.util.UUID.fromString(result.getTraceId()))
                .isEmpty());
    }

    @Test
    void standaloneServerRegistersKnowledgeWorkflowNodes() {
        assertTrue(nodeExecutors.has(io.aigoodle.workflow.graph.NodeType.KNOWLEDGE_RETRIEVAL));
        assertTrue(nodeExecutors.has(io.aigoodle.workflow.graph.NodeType.DOCUMENT_EXTRACTOR));
    }

    @Test
    void standaloneServerExposesAgentScopeAndAcceptsNativeOnlyAsAnAlias() {
        assertTrue(runtimes.runtimeTypes().contains("AGENTSCOPE"));
        assertFalse(runtimes.runtimeTypes().contains("NATIVE"));
        assertTrue(runtimes.available("NATIVE"));
        assertTrue(runtimes.available("AGENTSCOPE"));
        assertTrue(runtimes.capabilities("NATIVE").synchronousExport());
        assertTrue(runtimes.capabilities("AGENTSCOPE").structuredOutput());
        assertTrue(agentScopeFactory instanceof io.aigoodle.runtime.agentscope.DefaultAgentScopeAgentFactory);
    }

    @Test
    void servesHealthAndModelCatalogFromStandaloneServer() {
        client.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");
        client.get()
                .uri("/agent-start/model-providers")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .jsonPath("$.data")
                .isArray();
    }

    @Test
    void exposesWorkflowPluginEntriesWithoutInstallationOrConfiguration() {
        assertTrue(tools.has("connector__plugin__media_audio__synthesize"));
        assertTrue(tools.has("connector__plugin__media_audio__transcribe"));
        client.get()
                .uri("/agent-start/workflow-plugin-nodes")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.data[?(@.pluginId == 'media.image')]").isNotEmpty()
                .jsonPath("$.data[?(@.pluginId == 'media.video')]").isNotEmpty()
                .jsonPath("$.data[?(@.pluginId == 'media.audio' && @.id == 'synthesize')]").isNotEmpty()
                .jsonPath("$.data[?(@.pluginId == 'media.audio' && @.id == 'transcribe')]").isNotEmpty()
                .jsonPath("$.data[?(@.pluginId == 'media.compose' && @.id == 'compose')]").isNotEmpty()
                .jsonPath("$.data[?(@.id == 'timeline')].defaults.mode").value(org.hamcrest.Matchers.hasItem("TIMELINE"))
                .jsonPath("$.data[*].configurationSchema").doesNotExist();
    }

    @Test
    void discoversRetrievalToolsAndPlatformChannels() {
        client.get()
                .uri("/agent-start/tools")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data[?(@.name == 'knowledge_search')]")
                .isNotEmpty();
        client.get()
                .uri("/agent-start/channels")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .jsonPath("$.data")
                .isArray();
    }

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private AgentEvaluationRunner evaluationRunner;

    @Test
    void governedToolHttpInvocationPublishesMetrics() {
        double before =
                meterRegistry.find("spring.agent.tools.executions").tag("tool", "calculator").counters().stream()
                        .mapToDouble(counter -> counter.count())
                        .sum();
        client.post()
                .uri("/agent-start/tools/calculator/invoke")
                .bodyValue(Map.of("expression", "2*(3+4)"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data")
                .isEqualTo("14");
        double after = meterRegistry.find("spring.agent.tools.executions").tag("tool", "calculator").counters().stream()
                .mapToDouble(counter -> counter.count())
                .sum();
        assertEquals(before + 1, after);
        assertNotNull(evaluationRunner);
    }

    @Test
    void emptyDatasetSupportsLegacyCreationAndMetadataLifecycle() {
        for (String technique : new String[] {"ECONOMY", "HIGH_QUALITY"}) {
            byte[] body = client.post()
                    .uri("/agent-start/datasets")
                    .bodyValue(Map.of("name", "小智AI机器人使用手册", "indexingTechnique", technique))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.data.indexingTechnique")
                    .isEqualTo("HIGH_QUALITY")
                    .jsonPath("$.data.documentCount")
                    .isEqualTo(0)
                    .returnResult()
                    .getResponseBody();
            String id = JsonUtils.readTree(new String(body, StandardCharsets.UTF_8))
                    .path("data")
                    .path("id")
                    .asText();
            client.get()
                    .uri("/agent-start/datasets/" + id)
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.data.name")
                    .isEqualTo("小智AI机器人使用手册");
            client.put()
                    .uri("/agent-start/datasets/" + id)
                    .bodyValue(Map.of("name", "使用手册（更新）", "description", "待导入文档"))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.data.name")
                    .isEqualTo("使用手册（更新）");
            client.post()
                    .uri("/agent-start/datasets/" + id + "/documents/text")
                    .bodyValue(Map.of("name", "manual", "text", "Configure an embedding model first."))
                    .exchange()
                    .expectStatus()
                    .is4xxClientError()
                    .expectBody()
                    .jsonPath("$.code")
                    .isEqualTo("embedding_model_required");
            client.get()
                    .uri("/agent-start/datasets/" + id + "/documents")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.data")
                    .isEmpty();
            client.delete()
                    .uri("/agent-start/datasets/" + id)
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
    }

    @Test
    void reactiveMultipartUploadAndPreviewUseTheExistingApiProtocol() {
        httpMapper.readValue(
                "{\"providerName\":\"fake\",\"modelName\":\"hash-embed\",\"modelType\":\"TEXT_EMBEDDING\"}",
                ModelRegistration.class);
        byte[] model = client.post()
                .uri("/agent-start/models")
                .bodyValue(Map.of(
                        "providerName",
                        "fake",
                        "modelName",
                        "hash-embed",
                        "modelType",
                        "TEXT_EMBEDDING",
                        "credentials",
                        Map.of("dimensions", 32)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .returnResult()
                .getResponseBody();
        String embeddingId = JsonUtils.readTree(new String(model, StandardCharsets.UTF_8))
                .path("data")
                .path("id")
                .asText();
        byte[] created = client.post()
                .uri("/agent-start/datasets")
                .bodyValue(Map.of("name", "multipart-regression", "indexingTechnique", "HIGH_QUALITY"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .returnResult()
                .getResponseBody();
        String datasetId = JsonUtils.readTree(new String(created, StandardCharsets.UTF_8))
                .path("data")
                .path("id")
                .asText();
        client.put()
                .uri("/agent-start/datasets/" + datasetId)
                .bodyValue(Map.of("embeddingModelId", embeddingId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.embeddingModelId")
                .isEqualTo(embeddingId);
        var upload = multipart("upload.txt", "A small document for reactive upload.");
        client.post()
                .uri("/agent-start/datasets/" + datasetId + "/documents/upload")
                .bodyValue(upload.build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .jsonPath("$.data.name")
                .isEqualTo("upload.txt")
                .jsonPath("$.data.tenantId")
                .isEqualTo("default");
        client.post()
                .uri("/agent-start/datasets/preview-chunks")
                .bodyValue(
                        multipart("preview.txt", "Preview this uploaded text.").build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .jsonPath("$.data.totalChunks")
                .isEqualTo(1);
        client.post()
                .uri("/agent-start/datasets/preview-chunks")
                .bodyValue(multipart("oversized.txt", "x".repeat(256)).build())
                .exchange()
                .expectStatus()
                .isEqualTo(413)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("upload_too_large");
        var invalidRule = multipart("preview.txt", "Some text.");
        invalidRule.part("rule", "{invalid");
        client.post()
                .uri("/agent-start/datasets/preview-chunks")
                .bodyValue(invalidRule.build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("rule_invalid");
        client.post()
                .uri("/agent-start/datasets/preview-chunks")
                .bodyValue(multipart("empty.txt", "").build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("file_required");
    }

    @Test
    void skillPackageUsesReactiveIdentityAndDoesNotExposeExecutableContent() throws Exception {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("SKILL.md"));
            zip.write("---\nname: example-skill\ndescription: Test only\n---\nReport".getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new java.util.zip.ZipEntry("scripts/main.py"));
            zip.write("print(123)".getBytes(StandardCharsets.UTF_8));
        }
        var parts = new MultipartBodyBuilder();
        parts.part("file", new ByteArrayResource(bytes.toByteArray())).filename("demo.zip");
        var response = client.post()
                .uri("/agent-start/skills/upload")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(parts.build())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.status")
                .isEqualTo("DRAFT")
                .jsonPath("$.data.script")
                .doesNotExist()
                .returnResult();
        var data = httpMapper.readTree(response.getResponseBody()).path("data");
        String path = "/agent-start/skills/" + data.path("id").asText();
        client.get()
                .uri(path + "/package")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.script")
                .isEqualTo("print(123)")
                .jsonPath("$.data.sandboxAvailable")
                .isEqualTo(false);
        client.post()
                .uri(path + "/status")
                .bodyValue(Map.of("status", "PUBLISHED", "version", 1))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.version")
                .isEqualTo(2);
        client.post()
                .uri(path + "/execute")
                .bodyValue(Map.of("version", 2, "stdin", ""))
                .exchange()
                .expectStatus()
                .isBadRequest();
        client.delete().uri(path).exchange().expectStatus().isOk();
    }

    private static MultipartBodyBuilder multipart(String filename, String text) {
        var builder = new MultipartBodyBuilder();
        builder.part("file", new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8)) {
                    @Override
                    public String getFilename() {
                        return filename;
                    }
                })
                .contentType(MediaType.TEXT_PLAIN);
        return builder;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestModels {
        @Bean
        ThreadProbeController threadProbeController() {
            return new ThreadProbeController();
        }

        @Bean
        ModelProvider testEmbeddingProvider() {
            return new FakeEmbeddingProvider();
        }
    }

    @org.springframework.web.bind.annotation.RestController
    static class ThreadProbeController {
        @org.springframework.web.bind.annotation.GetMapping("/test/request-thread")
        Map<String, Object> requestThread() {
            return Map.of(
                    "thread",
                    Thread.currentThread().getName(),
                    "tenant",
                    io.aigoodle.common.context.UserContextHolder.currentTenantId(),
                    "user",
                    io.aigoodle.common.context.UserContextHolder.currentUserId());
        }
    }

    @Test
    void synchronousControllersUseWorkerThreadsWithTrustedIdentity() {
        client.get()
                .uri("/test/request-thread")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.thread")
                .value(value -> assertTrue(value.toString().startsWith("agentstart-http-")))
                .jsonPath("$.tenant")
                .isEqualTo("default")
                .jsonPath("$.user")
                .isEqualTo("demo-user");
    }
}
