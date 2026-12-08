package io.aigoodle.telemetry.server;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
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
    @Autowired
    WebTestClient client;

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
