package io.aigoodle.telemetry.server;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.client.*;
import io.aigoodle.telemetry.core.*;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:remote-collector;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
            "observability.collector.api-key=remote-key",
            "observability.collector.tenant-id=tenant",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/remote-collector-test-${random.uuid}"
        })
class RemoteCollectorE2eTest {
    @Value("${local.server.port}")
    int port;

    @TempDir
    Path directory;

    @Test
    void capturesDurablySendsToRealHttpCollectorAndQueriesTheSameTrace() {
        var client = new RemoteObservationClient("http://127.0.0.1:" + port, "remote-key", Map.of());
        try (var exporter = new DurableBatchExporter(directory, client, 100, 1000000, 100000)) {
            var tracer = new DefaultObservationTracer(exporter);
            var root = tracer.start(
                    "workflow",
                    RunType.chain,
                    Map.of("query", "question"),
                    Map.of("tenant_id", "tenant", "app_id", "remote-app"));
            try (var scope = ObservationContext.open(root.context())) {
                var child = tracer.start("retriever", RunType.retriever, Map.of("query", "question"), Map.of());
                child.outputs(Map.of(
                        "documents", java.util.List.of(Map.of("page_content", "document", "metadata", Map.of()))));
                child.success();
            }
            root.outputs(Map.of("answer", "answer"));
            root.success();
            exporter.flush();
            assertThat(exporter.health().get("pending")).isEqualTo(0);
            var page = client.query(new RunQuery("tenant", "remote-app", null, null, null, true, 20, 0));
            assertThat(page.total()).isEqualTo(1);
            assertThat(client.trace("tenant", root.context().traceId()))
                    .hasSize(2)
                    .allMatch(run -> run.endTime() != null);
            assertThat(client.find("tenant", root.context().runId())
                            .orElseThrow()
                            .outputs())
                    .containsEntry("answer", "answer");
            assertThatThrownBy(() -> client.query(new RunQuery("other", "remote-app", null, null, null, true, 20, 0)))
                    .isInstanceOf(IllegalStateException.class);
        }
    }
}
