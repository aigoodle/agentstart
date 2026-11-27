package io.aigoodle.knowledge.pgvector;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.memory.*;
import io.aigoodle.model.service.ModelService;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Real pgvector integration with local deterministic embeddings; never calls an external model. */
@EnabledIfEnvironmentVariable(named = "MEMORY_PGVECTOR_TEST_URL", matches = ".+")
class PgVectorMemoryIntegrationTest {
    private JdbcTemplate jdbc;
    private PgVectorMemoryIndex index;
    private String table;

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                System.getenv("MEMORY_PGVECTOR_TEST_URL"),
                System.getenv().getOrDefault("MEMORY_PGVECTOR_TEST_USER", "memory_test"),
                System.getenv().getOrDefault("MEMORY_PGVECTOR_TEST_PASSWORD", "memory_test")));
        table = "memory_test_" + UUID.randomUUID().toString().replace("-", "");
        var properties = new PgVectorMemoryProperties();
        properties.setDimensions(3);
        properties.setInitializeSchema(true);
        properties.setTableName(table);
        properties.setEmbeddingModelId("test-embedding");
        properties.setSimilarityThreshold(.6);
        ModelService models = mock(ModelService.class);
        when(models.getEmbeddingModel(anyString(), eq("test-embedding"))).thenReturn(new LocalEmbedding());
        index = new PgVectorMemoryIndex(jdbc, models, properties);
    }

    @AfterEach
    void cleanup() {
        if (jdbc != null) jdbc.execute("DROP TABLE IF EXISTS " + table);
    }

    @Test
    void searchesTheEntirePersonsMemoryAndFiltersTenantAndOwnerBeforeTopK() {
        var alice = item("tenant-a", "alice", "database preference", "app-a");
        var bob = item("tenant-a", "bob", "database preference", "app-b");
        var otherTenant = item("tenant-b", "alice", "database preference", "app-c");
        index.upsert(alice);
        index.upsert(bob);
        index.upsert(otherTenant);
        for (int i = 0; i < 20; i++) index.upsert(item("tenant-a", "alice", "unrelated " + i, "app-b"));
        // Chinese query has no literal overlap with the English record.
        var hits = index.search(new MemoryQuery("tenant-a", "alice", null, "生产数据库", Set.of(MemoryTier.LONG_TERM), 1));
        assertThat(hits).extracting(LongTermMemoryIndex.Match::id).containsExactly(alice.id());
        String metadata = jdbc.queryForObject(
                "SELECT metadata::text FROM " + table + " WHERE id=?::uuid", String.class, alice.id());
        assertThat(metadata).contains("sourceAppId", "app-a", "createdAt", "updatedAt", "alice");
    }

    @Test
    void upsertsAndDeletesByStableIdAndPersonalScope() {
        var original = item("t", "alice", "database preference", "app-a");
        index.upsert(original);
        index.upsert(new MemoryItem(
                original.id(),
                "t",
                "alice",
                null,
                MemoryTier.LONG_TERM,
                MemoryRole.FACT,
                "updated database preference",
                .9,
                original.createdAt(),
                null,
                0,
                original.metadata(),
                Instant.now(),
                null));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                .isEqualTo(1);
        index.delete("t", "bob", original.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                .isEqualTo(1);
        index.delete("t", "alice", original.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class))
                .isZero();
    }

    private static MemoryItem item(String tenant, String owner, String text, String app) {
        return new MemoryItem(
                UUID.randomUUID().toString(),
                tenant,
                owner,
                null,
                MemoryTier.LONG_TERM,
                MemoryRole.FACT,
                text,
                .9,
                Instant.now(),
                null,
                0,
                Map.of("sourceAppId", app));
    }

    static class LocalEmbedding implements EmbeddingModel {
        public int dimensions() {
            return 3;
        }

        private float[] vector(String text) {
            return text.contains("database") || text.contains("数据库") ? new float[] {1, 0, 0} : new float[] {0, 1, 0};
        }

        public float[] embed(Document document) {
            return vector(document.getText());
        }

        public EmbeddingResponse call(EmbeddingRequest request) {
            List<Embedding> embeddings = new ArrayList<>();
            for (int i = 0; i < request.getInstructions().size(); i++)
                embeddings.add(new Embedding(vector(request.getInstructions().get(i)), i));
            return new EmbeddingResponse(embeddings);
        }
    }
}
