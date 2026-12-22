package io.aigoodle.memory;

import static io.aigoodle.memory.MemoryInspector.View.*;
import static org.assertj.core.api.Assertions.*;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.memory.MemoryInspector.Query;
import io.aigoodle.memory.entity.MemoryEntity;
import io.aigoodle.memory.mapper.MemoryInspectionMapper;
import io.aigoodle.memory.mapper.MemoryMapper;
import io.aigoodle.memory.store.JdbcMemoryInspector;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(classes = MemoryPersistenceIntegrationTest.TestApplication.class)
@TestPropertySource(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:inventory;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:db/memory-schema.sql",
            "spring-agent.memory.maintenance.enabled=false"
        })
@Sql("/db/memory-inspection-data.sql")
class MemoryInspectorTest {
    @Autowired
    MemoryInspector inspector;

    @Autowired
    MemoryInspectionMapper mapper;

    @Autowired
    MemoryMapper memories;

    @BeforeEach
    void setup() {
        UserContextHolder.set(
                CurrentUser.builder().userId("admin").tenantId("a").build());
    }

    @AfterEach
    void clear() {
        UserContextHolder.clear();
    }

    @Test
    void inventoriesActiveMemoriesSeparatelyFromSourcesWithoutCallingRecall() {
        assertThat(inspector.owners("", 1, 10).total()).isEqualTo(2);
        assertThat(inspector.owners("_", 1, 10).records()).extracting("ownerId").containsExactly("u_1");
        var result = inspector.search(new Query("u_1", ALL, "", null, null, 1, 10));
        assertThat(result.records()).extracting("id").containsExactly("5", "4", "3", "2");
        assertThat(result.counts())
                .containsEntry(ALL, 4L)
                .containsEntry(SHORT_TERM, 2L)
                .containsEntry(LONG_TERM, 2L)
                .containsEntry(CONVERSATION, 1L)
                .containsEntry(REVIEW, 2L);
        assertThat(inspector
                        .search(new Query("u_1", REVIEW, "", null, null, 1, 10))
                        .records())
                .extracting("issue")
                .containsExactly("NO_EXPIRY", "SOURCE_NOT_FOUND");
        assertThat(inspector
                        .search(new Query("u_1", ALL, "%", null, null, 1, 10))
                        .records())
                .extracting("id")
                .containsExactly("2");
        assertThat(inspector
                        .search(new Query("u_1", LONG_TERM, "高铁", null, null, 1, 10))
                        .records())
                .extracting("id")
                .containsExactly("3");
        assertThat(inspector
                        .search(new Query("u_1", CONVERSATION, null, "c", "app", 1, 10))
                        .records())
                .extracting("id")
                .containsExactly("1");
        assertThat(inspector
                        .search(new Query("u_1", CONVERSATION, null, "c2", "app", 1, 10))
                        .total())
                .isZero();
        assertThat(memories.selectList(Wrappers.lambdaQuery(MemoryEntity.class).eq(MemoryEntity::getTenantId, "a")))
                .allSatisfy(row -> assertThat(row.getAccessCount()).isZero());
        assertThatThrownBy(() -> inspector.search(new Query("", ALL, "", null, null, 1, 10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inspector.owners("", 1, 1000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mapperRejectsTenantParametersThatDisagreeWithTheAuthenticatedUser() {
        var forged = new MemoryInspectionMapper.Scope("b", LocalDateTime.now(ZoneOffset.UTC), null);
        var query = new Query("u_1", ALL, "", null, null, 1, 10);
        assertThatThrownBy(() -> mapper.countOwners(forged)).hasRootCauseInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> mapper.selectEntries(forged, query, 10, 0))
                .hasRootCauseInstanceOf(SecurityException.class);
    }

    @Test
    void mapsUtcTimestampsAndPaginatesOwnersAndMemoryRows() {
        var owners = inspector.owners(null, 2, 1);
        assertThat(owners.total()).isEqualTo(2);
        assertThat(owners.records())
                .containsExactly(new MemoryInspector.Owner("u_1", 1L, Instant.parse("2024-01-05T00:00:00Z")));
        var page = inspector.search(new Query("u_1", SHORT_TERM, "App", "c", "app", 2, 1));
        assertThat(page.total()).isEqualTo(2);
        var row = page.records().getFirst();
        assertThat(row.id()).isEqualTo("2");
        assertThat(row.appId()).isEqualTo("app");
        assertThat(row.updatedAt()).isEqualTo(Instant.parse("2024-01-02T00:00:00Z"));
        assertThat(row.expiresAt()).isEqualTo(Instant.parse("2999-01-01T00:00:00Z"));
        assertThat(row.issue()).isNull();
        assertThat(inspector
                        .search(new Query("u_1", LONG_TERM, null, "c", "app", 1, 10))
                        .records())
                .extracting("conversationId")
                .containsExactly("c");
    }

    @Test
    void treatsLikeMetacharactersAndQuotesAsLiteralContent() {
        String text = "优惠!_50%'";
        memories.update(
                null,
                Wrappers.lambdaUpdate(MemoryEntity.class)
                        .eq(MemoryEntity::getTenantId, "a")
                        .eq(MemoryEntity::getId, "3")
                        .set(MemoryEntity::getContent, text));
        assertThat(inspector
                        .search(new Query("u_1", ALL, text, null, null, 1, 10))
                        .records())
                .extracting("id")
                .containsExactly("3");
        assertThat(inspector
                        .search(new Query("u_1", ALL, "' OR 1=1 --", null, null, 1, 10))
                        .records())
                .isEmpty();
    }

    @Test
    void checksShortTermMessagesAgainstTheActualRoleAndContentInTheSameApp() {
        memories.update(
                null,
                Wrappers.lambdaUpdate(MemoryEntity.class)
                        .eq(MemoryEntity::getTenantId, "a")
                        .eq(MemoryEntity::getId, "1")
                        .set(MemoryEntity::getRole, "ASSISTANT"));
        assertThat(inspector
                        .search(new Query("u_1", REVIEW, "高铁", null, null, 1, 10))
                        .records())
                .extracting("id")
                .containsExactly("2");
        memories.update(
                null,
                Wrappers.lambdaUpdate(MemoryEntity.class)
                        .eq(MemoryEntity::getTenantId, "a")
                        .eq(MemoryEntity::getId, "1")
                        .set(MemoryEntity::getRole, "USER")
                        .set(MemoryEntity::getContent, "另一条消息"));
        assertThat(inspector
                        .search(new Query("u_1", REVIEW, "高铁", null, null, 1, 10))
                        .records())
                .extracting("id")
                .containsExactly("2");
        assertThat(inspector
                        .search(new Query("u_1", CONVERSATION, null, "c", "", 1, 10))
                        .total())
                .isZero();
    }

    @Test
    void mergesNotebookPagesInUpdateOrderAndReportsPartialCoverage() {
        var combined = new JdbcMemoryInspector(mapper, (tenant, owner, apps) -> {
            assertThat(tenant).isEqualTo("a");
            assertThat(owner).isEqualTo("u_1");
            assertThat(apps).containsExactly("app");
            return new WorkspaceMemoryReader.Snapshot(
                    List.of(
                            new WorkspaceMemoryReader.Document(
                                    "app", "MEMORY.md", "整理笔记", Instant.parse("2024-01-04T12:00:00Z")),
                            new WorkspaceMemoryReader.Document(
                                    "app", "2024-01-02.md", "每日记录", Instant.parse("2024-01-02T12:00:00Z"))),
                    true);
        });
        var ids = new java.util.ArrayList<String>();
        for (int page = 1; page <= 3; page++) {
            var result = combined.search(new Query("u_1", ALL, "", null, null, page, 2));
            assertThat(result.workspaceIncomplete()).isTrue();
            assertThat(result.total()).isEqualTo(6);
            result.records().forEach(entry -> ids.add(entry.id()));
        }
        assertThat(ids).containsExactly("5", "sdk:app:MEMORY.md", "4", "3", "sdk:app:2024-01-02.md", "2");
        assertThat(combined.search(new Query("u_1", LONG_TERM, "笔记", null, null, 1, 10))
                        .total())
                .isOne();
    }
}
