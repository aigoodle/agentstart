package io.aigoodle.server.codex;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.plugin.codex.*;
import io.aigoodle.plugin.codex.CodexJobs.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.web.reactive.server.WebTestClient;

class CodexControllerTest {
    private static final String API = "/agent-start/codex/v1";
    private static final String LEASE = "X-Lease-Token";
    private static final String CALLER = "Bearer " + "a".repeat(36);
    private static final String DEVICE = "Bearer " + "b".repeat(36);
    private static final Worker WORKER = new Worker("tenant", "pc1");
    private static final Caller PRINCIPAL = new Caller("tenant", "user", "api", Set.of("pc1"));
    private static final Instant TIME = Instant.parse("2026-12-25T12:00:00Z");
    private static final byte[] DATA = "ok".getBytes(StandardCharsets.UTF_8);
    private final EmbeddedDatabase db = new EmbeddedDatabaseBuilder()
            .generateUniqueName(true)
            .setType(EmbeddedDatabaseType.H2)
            .addScript("classpath:db/codex-schema.sql")
            .build();
    private final CodexJobs jobs;
    private final WebTestClient http;

    /** Only file storage is stubbed. The router, roles, HTTP codecs and database execute together. */
    private static class Files implements CodexFiles {
        public void checkSlot(String slot) {}

        public void checkInput(Caller caller, String id) {}

        public Binary read(Caller caller, String id) {
            if ("unavailable".equals(id)) throw new IllegalStateException("private storage key");
            assertThat(caller).isEqualTo(PRINCIPAL);
            return new Binary("报告.md", "text/markdown", DATA);
        }

        public String stage(
                Caller caller, String job, String attempt, Origin origin, String slot, String sha, byte[] bytes) {
            assertThat(caller).isEqualTo(PRINCIPAL);
            assertThat(bytes).isEqualTo(DATA);
            return "out";
        }

        public void publish(Caller caller, String job, String attempt, Upload upload) {}
    }

    CodexControllerTest() throws Exception {
        var properties = new CodexProperties(
                false,
                16,
                60,
                List.of(new CodexProperties.Client("api", "tenant", "user", Set.of("pc1"), tokenHash(CALLER))),
                List.of(new CodexProperties.Device("tenant", "pc1", tokenHash(DEVICE))),
                List.of());
        var access = new CodexAccess(properties);
        jobs = new JdbcCodexJobs(
                new JdbcTemplate(db),
                new DataSourceTransactionManager(db),
                new Files(),
                Clock.fixed(TIME, ZoneOffset.UTC),
                Duration.ofSeconds(60),
                access);
        http = WebTestClient.bindToController(new CodexController(jobs, access))
                .configureClient()
                .baseUrl(API)
                .build();
    }

    @AfterEach
    void shutdown() {
        db.shutdown();
    }

    private static String tokenHash(String authorization) throws Exception {
        var bytes = authorization.substring(7).getBytes(StandardCharsets.UTF_8);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void authenticatedCallerCreatesReadsAndCancels() {
        http.post()
                .uri("/jobs")
                .header(HttpHeaders.AUTHORIZATION, CALLER)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        """
                        {"clientRequestId":"r","targetId":"pc1","instruction":"check","outputMode":"RESULT_ONLY"}
                        """)
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("QUEUED")
                .jsonPath("$.deadlineAt")
                .isEqualTo(TIME.plusSeconds(1800).toString())
                .jsonPath("$.leaseToken")
                .doesNotExist();
        var job = jobs.claim(WORKER, "pick").job();
        String path = "/jobs/" + job.jobId();
        http.get()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, CALLER)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HttpHeaders.CACHE_CONTROL, "no-store")
                .expectBody()
                .jsonPath("$.jobId")
                .isEqualTo(job.jobId());
        http.post()
                .uri(path + "/cancel")
                .header(HttpHeaders.AUTHORIZATION, CALLER)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("CANCELLED");
    }

    @Test
    void rejectsAbsentDuplicateAndWrongRoleCredentialsBeforeReadingBodies() {
        http.get().uri("/jobs/j1").exchange().expectStatus().isUnauthorized();
        http.get()
                .uri("/jobs/j1")
                .header(HttpHeaders.AUTHORIZATION, CALLER, DEVICE)
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.post()
                .uri("/worker/claim")
                .header(HttpHeaders.AUTHORIZATION, CALLER)
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.get()
                .uri("/jobs/j1")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.post()
                .uri("/worker/jobs/j1/attempts/a1/artifacts")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    @Test
    void rejectsUnknownPropertiesDuplicateKeysCoercionAndInvalidPollSettings() {
        for (String body : List.of(
                "{\"claimRequestId\":\"q\",\"waitSeconds\":0,\"tenantId\":\"other\"}",
                "{\"claimRequestId\":\"q\",\"waitSeconds\":0,\"waitSeconds\":0}",
                "{\"claimRequestId\":1,\"waitSeconds\":0}",
                "{\"claimRequestId\":\"q\",\"waitSeconds\":\"0\"}",
                "{\"claimRequestId\":\"q\",\"waitSeconds\":0.2}",
                "{\"claimRequestId\":\"q\",\"waitSeconds\":26}",
                "{\"claimRequestId\":\"q\",\"waitSeconds\":null}",
                "{\"claimRequestId\":\"q\"}",
                "null",
                "[]",
                "{}",
                "{",
                "{}{}")) {
            http.post()
                    .uri("/worker/claim")
                    .header(HttpHeaders.AUTHORIZATION, DEVICE)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody()
                    .jsonPath("$.code")
                    .exists();
        }
        http.post()
                .uri("/jobs")
                .header(HttpHeaders.AUTHORIZATION, CALLER)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(" ".repeat(300_000))
                .exchange()
                .expectStatus()
                .isEqualTo(413);
    }

    @Test
    void pollTimesOutAndReusesAClaimAfterLostResponse() {
        http.post()
                .uri("/worker/claim")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"claimRequestId\":\"empty\",\"waitSeconds\":1}")
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody()
                .isEmpty();
        var session = claim(false);
        http.post()
                .uri("/worker/claim")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"claimRequestId\":\"q\",\"waitSeconds\":0}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.leaseToken")
                .isEqualTo(session.leaseToken())
                .jsonPath("$.leaseUntil")
                .isEqualTo(TIME.plusSeconds(60).toString());
    }

    private Claim claim(boolean files) {
        jobs.create(
                PRINCIPAL,
                new Create(
                        "r",
                        "pc1",
                        "check",
                        List.of("input", "unavailable"),
                        files ? "FILES_REQUIRED" : "RESULT_ONLY",
                        files ? List.of("报告.md") : List.of(),
                        null),
                null);
        return jobs.claim(WORKER, "q");
    }

    private String attempt(Claim session) {
        return "/worker/jobs/" + session.job().jobId() + "/attempts/" + session.attemptId();
    }

    @Test
    void leaseRequiredForHeartbeatAndTerminalOperations() {
        var session = claim(false);
        post(session, "/heartbeat", "{\"phase\":\"RUNNING\"}")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.leaseUntil")
                .isEqualTo(TIME.plusSeconds(60).toString());
        post(session, "/complete", "{\"requestId\":\"r\",\"text\":\"ok\",\"artifactIds\":[]}")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("SUCCEEDED");
        post(session, "/fail", "{\"requestId\":\"f\",\"code\":\"BLOCKED\",\"message\":\"reason\"}")
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.code")
                .exists();
    }

    private WebTestClient.ResponseSpec post(Claim session, String suffix, String body) {
        return http.post()
                .uri(attempt(session) + suffix)
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .header(LEASE, session.leaseToken())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    @Test
    void servesBinaryAttachmentsAndHidesInternalErrors() {
        var session = claim(true);
        http.get()
                .uri(attempt(session) + "/inputs/input")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .header(LEASE, session.leaseToken())
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueMatches(HttpHeaders.CONTENT_DISPOSITION, "attachment;.*filename\\*=UTF-8''%.*")
                .expectBody(byte[].class)
                .isEqualTo(DATA);
        http.get()
                .uri(attempt(session) + "/inputs/unavailable")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .header(LEASE, session.leaseToken())
                .exchange()
                .expectStatus()
                .is5xxServerError()
                .expectBody()
                .jsonPath("$.message")
                .isEqualTo("暂时无法处理请求");
    }

    @Test
    void multipartEnforcesLimitsAndAllowsOnlyCommittedOutputDownloads() throws Exception {
        var session = claim(true);
        upload(session, new byte[17], false).expectStatus().isEqualTo(413);
        upload(session, DATA, true).expectStatus().isBadRequest();
        http.post()
                .uri(attempt(session) + "/artifacts")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .header(LEASE, session.leaseToken())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue("missing boundary")
                .exchange()
                .expectStatus()
                .isBadRequest();
        http.post()
                .uri(attempt(session) + "/artifacts")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .header(LEASE, session.leaseToken())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus()
                .isEqualTo(415);
        upload(session, DATA, false)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.artifactId")
                .isEqualTo("out");
        String path = "/jobs/" + session.job().jobId() + "/artifacts/out";
        http.get()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, CALLER)
                .exchange()
                .expectStatus()
                .isNotFound();
        post(session, "/complete", "{\"requestId\":\"r\",\"text\":\"ok\",\"artifactIds\":[\"out\"]}")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("SUCCEEDED");
        http.get()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, CALLER)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .expectBody(byte[].class)
                .isEqualTo(DATA);
    }

    private WebTestClient.ResponseSpec upload(Claim session, byte[] bytes, boolean extra) throws Exception {
        var form = new MultipartBodyBuilder();
        form.part("file", new ByteArrayResource(bytes)).filename("report.md");
        form.part("slot", "报告.md");
        form.part(
                "sha256",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        if (extra) form.part("slot", "duplicate");
        return http.post()
                .uri(attempt(session) + "/artifacts")
                .header(HttpHeaders.AUTHORIZATION, DEVICE)
                .header(LEASE, session.leaseToken())
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .bodyValue(form.build())
                .exchange();
    }
}
