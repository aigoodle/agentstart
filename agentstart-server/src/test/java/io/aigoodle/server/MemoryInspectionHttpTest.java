package io.aigoodle.server;

import io.aigoodle.memory.MemoryManager;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:memoryhttp;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=memory-integration-test-secret",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/memory-http-${random.uuid}",
            "spring-agent.agentscope.workspace=${java.io.tmpdir}/memory-workspace-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false"
        })
@Import(ArtifactHttpIntegrationTest.Storage.class)
@AutoConfigureWebTestClient
class MemoryInspectionHttpTest {
    @Autowired
    WebTestClient client;

    @Autowired
    MemoryManager memory;

    @Test
    void administratorCanInspectAnotherOwnersExchangeAndTraceItsSource() {
        memory.rememberExchange("default", "memory-owner", "conversation", "我喜欢高铁", "好的", "app");
        client.post()
                .uri("/agent-start/memories/owners")
                .bodyValue(Map.of("keyword", "memory-owner", "page", 1, "pageSize", 20))
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectBody()
                .jsonPath("$.data.records[0].ownerId")
                .isEqualTo("memory-owner");
        client.post()
                .uri("/agent-start/memories/search")
                .bodyValue(Map.of(
                        "ownerId", "memory-owner", "view", "SHORT_TERM", "keyword", "高铁", "page", 1, "pageSize", 10))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.records[0].content")
                .isEqualTo("我喜欢高铁")
                .jsonPath("$.data.records[0].updatedAt")
                .isNotEmpty()
                .jsonPath("$.data.counts.SHORT_TERM")
                .isEqualTo(1)
                .jsonPath("$.data.counts.REVIEW")
                .isEqualTo(0)
                .jsonPath("$.data.counts.CONVERSATION")
                .isEqualTo(1);
    }
}
