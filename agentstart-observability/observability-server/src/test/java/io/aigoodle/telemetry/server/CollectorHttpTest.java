package io.aigoodle.telemetry.server;

import static org.assertj.core.api.Assertions.*;

import com.google.rpc.Code;
import com.google.rpc.Status;
import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import io.aigoodle.telemetry.otlp.OtlpSnapshotCodec;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:collector;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
            "observability.collector.api-key=test-key",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/collector-test-${random.uuid}",
            "observability.collector.tenant-id=t"
        })
@AutoConfigureWebTestClient
class CollectorHttpTest {
    private static final MediaType PROTOBUF = MediaType.parseMediaType("application/x-protobuf");

    @Autowired
    WebTestClient client;

    @Test
    void acceptsEmptyProtobufAndGzippedSnapshotsWithTenantFromKey() throws Exception {
        // An empty ExportTraceServiceRequest (and its success response) encode to zero bytes.
        accepted(otlp().exchange());
        accepted(otlp().bodyValue(OtlpSnapshotCodec.encode("test", List.of()).toByteArray())
                .exchange());

        var updates = new ArrayList<RunUpdate>();
        var run = new DefaultObservationTracer(updates::addAll)
                .start("gzip", RunType.chain, Map.of("api_key", "secret"), Map.of("app_id", "otlp-app"));
        byte[] bytes = OtlpSnapshotCodec.encode("test", updates).toByteArray();
        accepted(
                otlp().header("Content-Encoding", "gzip").bodyValue(gzip(bytes)).exchange());
        client.get()
                .uri("/v1/runs/" + run.context().runId())
                .header("X-Api-Key", "test-key")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.extra.metadata.tenant_id")
                .isEqualTo("t")
                .jsonPath("$.extra.metadata['agentstart.status']")
                .isEqualTo("running")
                .jsonPath("$.inputs.api_key")
                .isEqualTo("[REDACTED]");
    }

    @Test
    void rejectsCrossTenantSnapshotsBeforeWritingAnyPartOfTheRequest() throws Exception {
        var updates = new ArrayList<RunUpdate>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var first = tracer.start("first", RunType.chain, Map.of(), Map.of("tenant_id", "t"));
        tracer.start("other", RunType.chain, Map.of(), Map.of("tenant_id", "other-tenant"));
        var bytes = OtlpSnapshotCodec.encode("test", updates).toByteArray();
        rejected(otlp().bodyValue(bytes).exchange(), 400, Code.INVALID_ARGUMENT);
        client.get()
                .uri("/v1/runs/" + first.context().runId())
                .header("X-Api-Key", "test-key")
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    @Test
    void authenticatesBeforeParsingAndUsesProtobufStatusForBadRequests() throws Exception {
        byte[] malformed = {10, 1};
        rejected(
                client.post()
                        .uri("/v1/traces")
                        .contentType(PROTOBUF)
                        .bodyValue(malformed)
                        .exchange(),
                401,
                Code.UNAUTHENTICATED);
        rejected(
                otlp().header("X-Api-Key", "different-key").bodyValue(malformed).exchange(), 401, Code.UNAUTHENTICATED);
        rejected(otlp().contentType(MediaType.APPLICATION_JSON).bodyValue("{}").exchange(), 415, Code.INVALID_ARGUMENT);
        rejected(otlp().header("Content-Encoding", "br").bodyValue(malformed).exchange(), 415, Code.INVALID_ARGUMENT);
        rejected(otlp().bodyValue(malformed).exchange(), 400, Code.INVALID_ARGUMENT);
        rejected(otlp().header("Content-Encoding", "gzip").bodyValue(malformed).exchange(), 400, Code.INVALID_ARGUMENT);
        byte[] missingIdentity = ExportTraceServiceRequest.newBuilder()
                .addResourceSpans(ResourceSpans.newBuilder()
                        .addScopeSpans(ScopeSpans.newBuilder()
                                .addSpans(Span.newBuilder().setName("private-span"))))
                .build()
                .toByteArray();
        rejected(otlp().bodyValue(missingIdentity).exchange(), 400, Code.INVALID_ARGUMENT);
    }

    @Test
    void limitsInflatedRequestSize() throws Exception {
        byte[] oversized = gzip(new byte[16 * 1024 * 1024 + 1]);
        rejected(
                otlp().header("Content-Encoding", "gzip").bodyValue(oversized).exchange(),
                413,
                Code.RESOURCE_EXHAUSTED);
    }

    private WebTestClient.RequestBodySpec otlp() {
        return client.post().uri("/v1/traces").header("X-Api-Key", "test-key").contentType(PROTOBUF);
    }

    private static byte[] gzip(byte[] bytes) throws Exception {
        var output = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(output)) {
            gzip.write(bytes);
        }
        return output.toByteArray();
    }

    private static void accepted(WebTestClient.ResponseSpec response) {
        response.expectStatus()
                .isOk()
                .expectHeader()
                .contentType(PROTOBUF)
                .expectBody()
                .isEmpty();
    }

    private static void rejected(WebTestClient.ResponseSpec response, int status, Code code) throws Exception {
        byte[] body = response.expectStatus()
                .isEqualTo(status)
                .expectHeader()
                .contentType(PROTOBUF)
                .expectBody()
                .returnResult()
                .getResponseBody();
        var error = Status.parseFrom(body);
        assertThat(error.getCode()).isEqualTo(code.getNumber());
        assertThat(error.getMessage()).doesNotContain("test-key", "private-span", "other-tenant");
    }

    @Test
    void authenticatesIngestsQueriesAndRejectsCrossTenantData() {
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var run = tracer.start(
                "workflow",
                RunType.chain,
                Map.of("question", "q", "api_key", "secret"),
                Map.of("tenant_id", "t", "app_id", "app"));
        run.outputs(Map.of("answer", "a"));
        run.success();
        client.get().uri("/v1/traces").exchange().expectStatus().isUnauthorized();
        client.post()
                .uri("/v1/runs/batch")
                .header("X-Api-Key", "test-key")
                .bodyValue(Map.of("updates", updates))
                .exchange()
                .expectStatus()
                .isOk();
        client.get()
                .uri("/v1/traces?app_id=app")
                .header("X-Api-Key", "test-key")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .isEqualTo(1)
                .jsonPath("$.items[0].run_type")
                .isEqualTo("chain")
                .jsonPath("$.items[0].inputs.api_key")
                .isEqualTo("[REDACTED]");
        client.get()
                .uri("/v1/runs/" + run.context().runId())
                .header("X-Api-Key", "test-key")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.outputs.answer")
                .isEqualTo("a");
        updates.clear();
        tracer.start("wrong", RunType.chain, Map.of(), Map.of("tenant_id", "other"));
        client.post()
                .uri("/v1/runs/batch")
                .header("X-Api-Key", "test-key")
                .bodyValue(Map.of("updates", updates))
                .exchange()
                .expectStatus()
                .isBadRequest();
        client.get()
                .uri("/v1/traces?limit=9999")
                .header("X-Api-Key", "test-key")
                .exchange()
                .expectStatus()
                .isBadRequest();
    }
}
