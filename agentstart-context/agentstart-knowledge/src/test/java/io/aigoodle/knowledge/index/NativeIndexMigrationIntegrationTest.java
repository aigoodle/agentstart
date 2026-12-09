package io.aigoodle.knowledge.index;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.agentscope.core.rag.store.InMemoryStore;
import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.ai.embedding.*;
import io.aigoodle.common.context.*;
import io.aigoodle.knowledge.KnowledgeTestApplication;
import io.aigoodle.knowledge.entity.*;
import io.aigoodle.knowledge.index.agentscope.AgentScopeVectorIndex;
import io.aigoodle.knowledge.mapper.*;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.model.service.ModelService;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Mono;

@SpringBootTest(
        classes = {KnowledgeTestApplication.class, NativeIndexMigrationIntegrationTest.Config.class},
        properties = {"spring.datasource.url=jdbc:h2:mem:native-migration;DB_CLOSE_DELAY=-1;MODE=PostgreSQL"})
class NativeIndexMigrationIntegrationTest {
    @TestConfiguration
    static class Config {
        @Bean
        VectorStoreFactory externalNativeStore() {
            return (dataset, embeddings) -> new AgentScopeVectorIndex(
                    InMemoryStore.builder().dimensions(2).build(), embeddings);
        }
    }

    @Autowired
    NativeIndexMigrationService migration;

    @Autowired
    DatasetMapper datasets;

    @Autowired
    SegmentMapper segments;

    @Autowired
    VectorStoreManager stores;

    @Autowired
    DatasetService service;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ModelService models;

    private AtomicBoolean failed;
    private AtomicInteger calls;

    @BeforeEach
    void setup() {
        failed = new AtomicBoolean();
        calls = new AtomicInteger();
        EmbeddingModel embedding = new EmbeddingModel() {
            public String getModelName() {
                return "offline";
            }

            public int getDimensions() {
                return 2;
            }

            public Mono<EmbeddingResponse> embed(ContentBlock block) {
                return Mono.defer(() -> {
                    calls.incrementAndGet();
                    return failed.get()
                            ? Mono.error(new IllegalStateException("embedding outage"))
                            : Mono.just(new EmbeddingResponse(new double[] {1, 0}, null));
                });
            }
        };
        when(models.getEmbeddingModel("default", "m")).thenReturn(embedding);
    }

    private DatasetEntity legacy() {
        var d = new DatasetEntity();
        d.setId(UUID.randomUUID().toString());
        d.setTenantId("default");
        d.setName("legacy");
        d.setEmbeddingModelId("m");
        d.setVectorEngine("SPRING_AI");
        datasets.insert(d);
        var s = new SegmentEntity();
        s.setTenantId("default");
        s.setDatasetId(d.getId());
        s.setDocumentId("doc");
        s.setContent("preserved content");
        s.setPosition(0);
        s.setMetadataJson("{}");
        s.setVectorId(UUID.randomUUID().toString());
        s.setEnabled(true);
        segments.insert(s);
        return d;
    }

    private void asUser(Runnable operation) {
        UserContextHolder.runAs(
                CurrentUser.builder()
                        .tenantId("default")
                        .userId("migration-user")
                        .build(),
                operation);
    }

    @Test
    void copiesVectorsAndOnlyThenActivatesWithoutReplacingBusinessSegments() {
        asUser(() -> {
            var d = legacy();
            assertThrows(io.aigoodle.common.exception.PlatformException.class, () -> stores.requireSearchable(d));
            var result = migration.migrate("default", d.getId());
            assertEquals(1, result.reembeddedSegments());
            var migrated = service.require("default", d.getId());
            assertEquals("AGENTSCOPE", migrated.getVectorEngine());
            assertNull(migrated.getNativeMigrationToken());
            assertEquals(
                    1L,
                    jdbc.queryForObject(
                            "SELECT COUNT(*) FROM goodle_document_segments WHERE dataset_id=?", Long.class, d.getId()));
            var hits = stores.getStore(migrated)
                    .similaritySearch(
                            VectorSearchRequest.builder().query("q").topK(1).build());
            assertEquals("preserved content", hits.getFirst().getText());
            assertTrue(migration.migrate("default", d.getId()).alreadyNative());
        });
    }

    @Test
    void failedEmbeddingKeepsLegacyMarkerAndReleasesTheMigrationLease() {
        asUser(() -> {
            var d = legacy();
            failed.set(true);
            assertThrows(RuntimeException.class, () -> migration.migrate("default", d.getId()));
            var persisted = service.require("default", d.getId());
            assertEquals("SPRING_AI", persisted.getVectorEngine());
            assertNull(persisted.getNativeMigrationToken());
            assertEquals(
                    "preserved content",
                    jdbc.queryForObject(
                            "SELECT content FROM goodle_document_segments WHERE dataset_id=?",
                            String.class,
                            d.getId()));
        });
    }

    @Test
    void anotherMigrationLeaseBlocksWorkBeforeAnyPaidEmbeddingCall() {
        asUser(() -> {
            var d = legacy();
            jdbc.update(
                    "UPDATE goodle_dataset SET native_migration_token='busy',native_migration_until=? WHERE id=?",
                    java.time.LocalDateTime.now().plusMinutes(30),
                    d.getId());
            assertThrows(
                    io.aigoodle.common.exception.PlatformException.class,
                    () -> migration.migrate("default", d.getId()));
            assertEquals(0, calls.get());
        });
    }
}
