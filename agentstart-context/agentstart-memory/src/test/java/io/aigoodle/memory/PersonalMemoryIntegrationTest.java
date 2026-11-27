package io.aigoodle.memory;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.common.context.*;
import io.aigoodle.memory.config.MemoryProperties;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(
        classes = PersonalMemoryIntegrationTest.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:personal-memory;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:db/memory-schema.sql",
            "spring-agent.memory.maintenance.enabled=false"
        })
class PersonalMemoryIntegrationTest {
    @Autowired
    MemoryManager memory;

    @Autowired
    MemoryStore store;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MemoryProperties properties;

    @Autowired
    Index index;

    @BeforeEach
    void setup() {
        UserContextHolder.clear();
        jdbc.update("DELETE FROM goodle_memories");
        index.documents.clear();
        index.matches = List.of();
        index.fail = false;
        properties.setShortTermTtl(Duration.ofDays(7));
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    @Test
    void sharesPersonalContextAcrossAppsButNotPeopleOrTenants() {
        memory.rememberExchange("t", "alice", "app-a-chat", "我偏好简洁的回答。", "好的", "app-a");
        var recalled = memory.personalContext("t", "alice", "app-b-chat", "回答", 10);
        assertThat(recalled)
                .anyMatch(item -> item.tier() == MemoryTier.LONG_TERM)
                .anyMatch(item -> item.tier() == MemoryTier.SHORT_TERM);
        assertThat(recalled).allMatch(item -> "app-a".equals(item.metadata().get("sourceAppId")));
        assertThat(memory.personalContext("t", "bob", "app-b-chat", "回答", 10)).isEmpty();
        assertThat(memory.personalContext("other", "alice", "app-b-chat", "回答", 10))
                .isEmpty();
        assertThat(memory.history("t", "alice", "app-b-chat", 10)).isEmpty();
        assertThat(memory.history("t", "alice", "app-a-chat", 10))
                .extracting(MemoryItem::content)
                .containsExactly("我偏好简洁的回答。", "好的");
    }

    @Test
    void shortTermExpiryDoesNotEraseTranscriptOrDurableFacts() {
        properties.setShortTermTtl(Duration.ofSeconds(-1));
        memory.rememberExchange("t", "alice", "c", "我叫小陈。", "你好", "a");
        assertThat(memory.recall(new MemoryQuery("t", "alice", null, null, Set.of(MemoryTier.SHORT_TERM), 10)))
                .isEmpty();
        new MemoryMaintenance(store).runOnce();
        assertThat(memory.history("t", "alice", "c", 10)).hasSize(2);
        assertThat(memory.recall(new MemoryQuery("t", "alice", null, null, Set.of(MemoryTier.LONG_TERM), 10)))
                .hasSize(1);
    }

    @Test
    void preservesAuditTimesAndMetadataAndUsesUtcForExpiry() {
        var written = memory.remember(new MemoryWrite(
                "t", "alice", "c", MemoryTier.SHORT_TERM, MemoryRole.USER, "audit", .5, Map.of("sourceAppId", "a")));
        Instant future = Instant.now().plusSeconds(1800);
        jdbc.update(
                "UPDATE goodle_memories SET expires_at=? WHERE id=?",
                LocalDateTime.ofInstant(future, ZoneOffset.UTC),
                written.id());
        var recalled = memory.recall(new MemoryQuery("t", "alice", "c", null, Set.of(MemoryTier.SHORT_TERM), 10))
                .getFirst();
        assertThat(recalled.createdAt())
                .isCloseTo(written.createdAt(), within(1, java.time.temporal.ChronoUnit.MILLIS));
        assertThat(recalled.updatedAt()).isEqualTo(recalled.createdAt());
        assertThat(recalled.metadata()).containsEntry("sourceAppId", "a");
        var again = store.find(new MemoryQuery("t", "alice", "c", null, Set.of(MemoryTier.SHORT_TERM), 10))
                .getFirst();
        assertThat(again.lastAccessedAt()).isNotNull();
        assertThat(again.accessCount()).isEqualTo(1);
    }

    @Test
    void extractsAllExplicitFactsAndUpdatesStableFactsWithoutChangingCreationTime() {
        memory.rememberExchange("t", "alice", "c1", "我叫小陈。我偏好简洁的回答。", "好", "a");
        var name = store.fact("t", "alice", "identity.name").orElseThrow();
        memory.rememberExchange("t", "alice", "c2", "我的名字是陈先生。我偏好详细的回答。", "好", "b");
        var updated = store.fact("t", "alice", "identity.name").orElseThrow();
        assertThat(updated.id()).isEqualTo(name.id());
        assertThat(updated.createdAt()).isEqualTo(name.createdAt());
        assertThat(updated.updatedAt()).isAfterOrEqualTo(name.updatedAt());
        var facts = memory.recall(new MemoryQuery("t", "alice", null, null, Set.of(MemoryTier.LONG_TERM), 10));
        assertThat(facts).extracting(MemoryItem::content).containsExactlyInAnyOrder("我的名字是陈先生", "我偏好详细的回答");
    }

    @Test
    void findsOldLiteralAndSemanticMemoriesBeyondTheRecentCandidateWindow() {
        var old = memory.remember(new MemoryWrite(
                "t",
                "alice",
                null,
                MemoryTier.LONG_TERM,
                MemoryRole.FACT,
                "PostgreSQL is the production database",
                .5,
                null));
        jdbc.update(
                "UPDATE goodle_memories SET created_at=?, updated_at=? WHERE id=?",
                LocalDateTime.of(2020, 1, 1, 0, 0),
                LocalDateTime.of(2020, 1, 1, 0, 0),
                old.id());
        for (int i = 0; i < 30; i++)
            memory.remember(new MemoryWrite(
                    "t", "alice", null, MemoryTier.LONG_TERM, MemoryRole.FACT, "unrelated topic " + i, .5, null));
        assertThat(memory.recall(new MemoryQuery("t", "alice", null, "PostgreSQL", Set.of(MemoryTier.LONG_TERM), 1)))
                .extracting(MemoryItem::id)
                .containsExactly(old.id());
        index.matches = List.of(new LongTermMemoryIndex.Match(old.id(), .6));
        assertThat(memory.recall(new MemoryQuery("t", "alice", null, "生产库", Set.of(MemoryTier.LONG_TERM), 1)))
                .extracting(MemoryItem::id)
                .containsExactly(old.id());
    }

    @Test
    void retriesIndexFailuresAndRemovesVectorsForForgottenConversationFacts() {
        memory.rememberExchange("t", "alice", "c", "我叫小陈。", "好", "a");
        index.fail = true;
        store.synchronizeIndex(100);
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM goodle_memories WHERE tier='LONG_TERM' AND index_pending=TRUE",
                        Integer.class))
                .isEqualTo(1);
        index.fail = false;
        store.synchronizeIndex(100);
        assertThat(index.documents).hasSize(1);
        memory.forgetConversation("t", "alice", "c");
        assertThat(memory.personalContext("t", "alice", "other", "姓名", 10)).isEmpty();
        store.synchronizeIndex(100);
        assertThat(index.documents).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM goodle_memories", Integer.class))
                .isZero();
    }

    @Test
    void resolvesAuthenticatedPersonalIdentityAndIsolatesAnonymousSessions() {
        UserContextHolder.set(
                CurrentUser.builder().tenantId("t").userId("alice").build());
        assertThat(MemoryIdentity.owner("c1")).isEqualTo("alice");
        assertThat(MemoryIdentity.owner("c2")).isEqualTo("alice");
        UserContextHolder.clear();
        assertThat(MemoryIdentity.owner("c1")).isNotEqualTo(MemoryIdentity.owner("c2"));
    }

    @Test
    void forgetsOnlyTheSpecifiedPersonsData() {
        memory.rememberExchange("t", "alice", "a", "我叫小陈。", "好", "app");
        memory.rememberExchange("t", "bob", "b", "我叫小王。", "好", "app");
        store.synchronizeIndex(100);
        memory.forgetPerson("t", "alice");
        store.synchronizeIndex(100);
        assertThat(memory.history("t", "alice", "a", 10)).isEmpty();
        assertThat(memory.history("t", "bob", "b", 10)).hasSize(2);
        assertThat(index.documents.values()).allMatch(item -> item.ownerId().equals("bob"));
    }

    static class Index implements LongTermMemoryIndex {
        final Map<String, MemoryItem> documents = new HashMap<>();
        List<Match> matches = List.of();
        boolean fail;

        public void upsert(MemoryItem item) {
            if (fail) throw new IllegalStateException("embedding temporarily unavailable");
            documents.put(item.id(), item);
        }

        public void delete(String tenant, String owner, String id) {
            documents.remove(id);
        }

        public List<Match> search(MemoryQuery query) {
            return matches;
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {
        @Bean
        Index index() {
            return new Index();
        }
    }
}
