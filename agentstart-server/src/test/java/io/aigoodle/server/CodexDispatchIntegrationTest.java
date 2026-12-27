package io.aigoodle.server;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.artifact.*;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.plugin.codex.CodexJobs;
import io.aigoodle.plugin.codex.CodexJobs.*;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.service.*;
import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.*;
import org.springframework.test.web.reactive.server.WebTestClient;

/** In-memory storage, real WebFlux and JDBC. Node tests explicitly select the offline executable. */
@SpringBootTest(
        classes = GoodleServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "server.address=127.0.0.1",
            "spring.datasource.url=jdbc:h2:mem:codexdispatch;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=codex-integration-test-only",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/codex-test-${random.uuid}",
            "management.health.redis.enabled=false",
            "spring-agent.codex.enabled=true",
            "spring-agent.demo.enabled=false",
            "spring-agent.codex.clients[0].tenant=default",
            "spring-agent.codex.clients[0].owner=tester",
            "spring-agent.codex.clients[0].id=test-api",
            "spring-agent.codex.clients[0].targets[0]=machine",
            "spring-agent.codex.clients[0].token-sha256=8a3452fc571ea0df4a5e2b88252be8a4aa6c485a8f691bd5ea52afa9c6985333",
            "spring-agent.codex.devices[0].tenant=default",
            "spring-agent.codex.devices[0].target-id=machine",
            "spring-agent.codex.devices[0].token-sha256=f4e46a42d2ac9eaeee6efea4eada421844e9a2db98979d6f85c6923fa1184b57",
            "spring-agent.codex.devices[1].tenant=default",
            "spring-agent.codex.devices[1].target-id=flow-machine",
            "spring-agent.codex.devices[1].token-sha256=2b6b9da4744150841dedc157201fa1a5f954e4472e1e5388f9b399c579bcc5c3",
            "spring-agent.codex.workflows[0].tenant=default",
            "spring-agent.codex.workflows[0].owner=tester",
            "spring-agent.codex.workflows[0].app-id=codex-app",
            "spring-agent.codex.workflows[0].targets[0]=flow-machine"
        })
@Import(CodexDispatchIntegrationTest.Storage.class)
@AutoConfigureWebTestClient
class CodexDispatchIntegrationTest {
    private static final String BASE = "/agent-start/codex/v1";
    private static final String AUTH = "Bearer test-codex-caller";

    @LocalServerPort
    int port;

    @Autowired
    WebTestClient client;

    @Autowired
    ArtifactService artifacts;

    @Autowired
    PersistentWorkflowRunner runner;

    @Autowired
    WorkflowCheckpointStore checkpoints;

    @Autowired
    CodexJobs jobs;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    @TestConfiguration
    static class Storage {
        @Bean
        ArtifactObjectStore objects() {
            return new ArtifactObjectStore() {
                final Map<String, byte[]> bytes = new ConcurrentHashMap<>();

                public Stored put(String key, String mime, Path file) throws Exception {
                    bytes.put(key, Files.readAllBytes(file));
                    return new Stored("private", key, Files.size(file));
                }

                public java.io.InputStream open(String bucket, String key, long offset, long length) {
                    return new ByteArrayInputStream(bytes.get(key), (int) offset, (int) length);
                }

                public String signedUrl(String bucket, String key, String filename, boolean download) {
                    throw new AssertionError("The worker should receive bytes only");
                }
            };
        }
    }

    @Test
    void defaultsAndDemoIdentityCannotDispatch() {
        client.get().uri(BASE + "/jobs/job").exchange().expectStatus().isUnauthorized();
        client.get()
                .uri(BASE + "/jobs/job")
                .header("Authorization", "Bearer test-codex-worker")
                .exchange()
                .expectStatus()
                .isUnauthorized();
        client.post()
                .uri(BASE + "/worker/claim")
                .header("Authorization", AUTH)
                .bodyValue(Map.of("claimRequestId", "one", "waitSeconds", 0))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        client.post()
                .uri(BASE + "/jobs")
                .header("Authorization", AUTH)
                .bodyValue(Map.of(
                        "clientRequestId",
                        "bad",
                        "instruction",
                        "hello",
                        "targetId",
                        "other",
                        "outputMode",
                        "RESULT_ONLY"))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    @Test
    void workflowCheckpointsResumeWithReadyFilesAndCancelQueuedJob() throws Exception {
        jdbc.update(
                "INSERT INTO goodle_apps (id,tenant_id,app_code,name,mode) VALUES ('codex-app','default','codex-it','Codex IT','workflow')");
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("task", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "codex")
                .with("actionId", "run")
                .with(
                        "inputs",
                        Map.of(
                                "targetId",
                                "flow-machine",
                                "instruction",
                                "prepare",
                                "outputMode",
                                "FILES_REQUIRED",
                                "requiredFiles",
                                List.of("report.md"))));
        graph.addNode(NodeDef.of("end", NodeType.END)
                .with("outputs", Map.of("files", "{{#task.files#}}", "text", "{{#task.result.data.text#}}")));
        graph.addEdge(EdgeDef.of("start", "task"));
        graph.addEdge(EdgeDef.of("task", "end"));
        UserContextHolder.set(
                CurrentUser.builder().tenantId("default").userId("tester").build());
        var worker = new Worker("default", "flow-machine");
        try {
            var options = WorkflowRunOptions.defaults().withAppId("codex-app");
            var wait = runner.start("default", "flow", "v1", graph, Map.of(), "conversation", options);
            assertThat(wait.getStatus()).as(wait.getError()).isEqualTo(WorkflowRunStatus.WAITING);
            var claim = jobs.claim(worker, "pickup");
            var lease = new Lease(worker, claim.job().jobId(), claim.attemptId(), claim.leaseToken());
            var checkpoint = checkpoints.require("default", wait.getRunId());
            assertThat(checkpoint.getVariablePoolJson())
                    .contains(claim.job().jobId())
                    .doesNotContain(claim.leaseToken());
            byte[] sample = "report".getBytes();
            String digest = HexFormat.of()
                    .formatHex(
                            java.security.MessageDigest.getInstance("SHA-256").digest(sample));
            Upload file = jobs.upload(lease, "report.md", digest, sample);
            assertThat(jobs.upload(lease, "report.md", digest, sample)).isEqualTo(file);
            assertThatThrownBy(() -> artifacts.get("default", "tester", file.artifactId()))
                    .isInstanceOf(IllegalArgumentException.class);
            var request = new Complete("done", "ready", List.of(file.artifactId()));
            assertThat(jobs.complete(lease, request)).isEqualTo(jobs.complete(lease, request));
            assertThat(artifacts.get("default", "tester", file.artifactId()).status())
                    .isEqualTo("READY");
            var result = runner.wakeSleep(checkpoint);
            assertThat(result.isSuccess()).as(result.getError()).isTrue();
            assertThat(result.output("text")).isEqualTo("ready");
            assertThat(JsonUtils.toJson(result.output("files"))).contains(file.artifactId());
            var other = runner.start("default", "flow", "v1", graph, Map.of(), "conversation", options);
            assertThat(runner.cancel("default", other.getRunId(), "cancel")).isTrue();
            assertThat(jobs.claim(worker, "after-cancel")).isNull();
        } finally {
            UserContextHolder.clear();
        }
    }

    private Job create(String instruction, List<String> inputs, List<String> outputs) {
        var request = new Create(
                UUID.randomUUID().toString(),
                "machine",
                instruction,
                inputs,
                outputs.isEmpty() ? "RESULT_ONLY" : "FILES_REQUIRED",
                outputs,
                1800);
        return client.post()
                .uri(BASE + "/jobs")
                .header("Authorization", AUTH)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(Job.class)
                .returnResult()
                .getResponseBody();
    }

    private Job get(Job job) {
        return client.get()
                .uri(BASE + "/jobs/" + job.jobId())
                .header("Authorization", AUTH)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Job.class)
                .returnResult()
                .getResponseBody();
    }

    private Process worker() throws Exception {
        var root = Path.of("../tools/codex-worker").toRealPath();
        var builder = new ProcessBuilder("node", "src/cli.ts", "--once")
                .directory(root.toFile())
                .redirectErrorStream(true);
        var env = builder.environment();
        env.keySet().retainAll(Set.of("PATH", "LANG", "TMPDIR"));
        env.put(
                "CODEX_BIN",
                root.resolve("test/fixtures/fake-codex.mjs").toRealPath().toString());
        env.put("AGENTSTART_CODEX_URL", "http://127.0.0.1:" + port + BASE);
        env.put("AGENTSTART_WORKER_TOKEN", "test-codex-worker");
        env.put("AGENTSTART_HEARTBEAT_MS", "200");
        return builder.start();
    }

    private void exited(Process p) throws Exception {
        try {
            assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
            assertThat(p.exitValue())
                    .as(new String(p.getInputStream().readAllBytes()))
                    .isZero();
        } finally {
            if (p.isAlive()) p.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "codex.test.worker", matches = "true")
    void workerDeliversAndStopsOnRealHttpCancellation() throws Exception {
        var text = create("summarize", List.of(), List.of());
        exited(worker());
        var textJob = get(text);
        assertThat(textJob.status()).as(textJob.toString()).isEqualTo("SUCCEEDED");
        assertThat(textJob.result().text()).isEqualTo("mock-ok");
        var input = artifacts.storeBytes(
                "default",
                "tester",
                "seed",
                "seed",
                "test",
                "原始.txt",
                "text/plain",
                "用户输入".getBytes(),
                new ArtifactService.LocalOrigin(null, null, null, null));
        var files = create("report", List.of(input.artifactId()), List.of("交付.md", "summary.json"));
        exited(worker());
        var completed = get(files);
        assertThat(completed.status()).as(completed.toString()).isEqualTo("SUCCEEDED");
        assertThat(completed.result().artifactIds()).hasSize(2);
        String path = BASE + "/jobs/" + files.jobId() + "/artifacts/";
        client.get()
                .uri(path + completed.result().artifactIds().getFirst())
                .header("Authorization", AUTH)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(byte[].class)
                .isEqualTo("mock-report\n用户输入".getBytes());
        client.get()
                .uri(path + input.artifactId())
                .header("Authorization", AUTH)
                .exchange()
                .expectStatus()
                .isNotFound();
        var bad = create("[missing]", List.of(), List.of("report.md"));
        exited(worker());
        assertThat(get(bad).error().code()).isEqualTo("MISSING_OUTPUT");
        var blocked = create("[blocked]", List.of(), List.of());
        exited(worker());
        assertThat(get(blocked).status()).isEqualTo("NEEDS_ATTENTION");
        var running = create("[wait]", List.of(), List.of());
        Process active = worker();
        try {
            org.awaitility.Awaitility.await().atMost(8, TimeUnit.SECONDS).until(() -> "RUNNING"
                    .equals(get(running).status()));
            client.post()
                    .uri(BASE + "/jobs/" + running.jobId() + "/cancel")
                    .header("Authorization", AUTH)
                    .exchange()
                    .expectStatus()
                    .isOk();
            exited(active);
            assertThat(get(running).status()).isEqualTo("CANCELLED");
        } finally {
            if (active.isAlive()) active.destroy();
        }
    }
}
