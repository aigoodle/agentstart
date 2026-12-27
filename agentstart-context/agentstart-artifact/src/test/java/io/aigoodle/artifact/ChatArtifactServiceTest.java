package io.aigoodle.artifact;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;

import io.aigoodle.artifact.ChatArtifactService.Ref;
import io.aigoodle.artifact.ChatArtifactService.Scope;
import io.aigoodle.artifact.ChatArtifactService.VersionConflictException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ChatArtifactServiceTest {
    private final Scope scope = new Scope("t", "owner", "app", "chat");
    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private final DriverManagerDataSource db =
            new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
    private final JdbcTemplate jdbc = new JdbcTemplate(db);
    private boolean fail;
    private final ArtifactService files = new ArtifactService(jdbc, new ArtifactObjectStore() {
        public Stored put(String key, String mime, Path path) throws IOException {
            if (fail) throw new IOException("store unavailable");
            byte[] bytes = Files.readAllBytes(path);
            objects.put(key, bytes);
            return new Stored("private", key, bytes.length);
        }

        public ByteArrayInputStream open(String bucket, String key, long offset, long length) {
            return new ByteArrayInputStream(objects.get(key), (int) offset, (int) length);
        }

        public String signedUrl(String bucket, String key, String filename, boolean download) {
            throw new AssertionError("Chat metadata should never sign a URL");
        }
    }, new ArtifactDownloader(1000));
    private final ChatArtifactService chat = new ChatArtifactService(db, files);

    @BeforeEach
    void prepare() {
        new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(db);
    }

    private Ref page(String turn, String content, String base) {
        return chat.save(scope, turn, 0, "page.html", "text/html", "html", "页面", content.getBytes(UTF_8), base);
    }

    private String card(Ref ref) {
        return "<agent-file data-ref-id=\"" + ref.refId() + "\"></agent-file>";
    }

    @Test
    void compactRepliesAreTurnBoundIdempotentAndLatestPerRunAcrossResumes() {
        var first = page("first", "one", null);
        var second = chat.save(scope, "first", 1, "doc.md", "text/markdown", "file", "说明", new byte[] {1}, null);
        chat.linkReply(scope, "first", "run", "raw source only");
        chat.linkReply(scope, "first", "run", "超".repeat(24000) + card(first));
        chat.linkReply(scope, "first", "run", "<agent-file data-ref-id=\"fake\"></agent-file>");
        chat.linkReply(scope, "unrelated", "run", card(first));
        assertThat(chat.replies(scope, List.of("run"))).isEmpty();
        String message = "已生成" + card(first) + card(second);
        chat.linkReply(scope, "first", "run", message);
        chat.linkReply(scope, "first", "run", card(second));
        assertThat(chat.replies(scope, List.of())).isEmpty();
        assertThat(chat.replies(scope, List.of("run", "missing"))).containsExactly(entry("run", message));
        assertThat(jdbc.queryForObject("SELECT COUNT(reply_body) FROM chat_artifact_ref", Integer.class)).isOne();
        var resumed = page("resumed", "two", first.refId());
        var separate = page("unrelated", "three", null);
        chat.linkReply(scope, "resumed", "run", card(resumed));
        chat.linkReply(scope, "unrelated", "another", card(separate));
        assertThat(chat.replies(scope, List.of("run", "another")))
                .containsOnly(entry("run", card(resumed)), entry("another", card(separate)));
        assertThat(chat.recent(scope, 10)).isEmpty();
        for (Scope other : List.of(
                new Scope("other", "owner", "app", "chat"), new Scope("t", "other", "app", "chat"),
                new Scope("t", "owner", "other", "chat"), new Scope("t", "owner", "app", "other")))
            assertThat(chat.replies(other, List.of("run"))).isEmpty();
    }

    @Test
    void conversationDeletionRemovesOnlyItsReferencesAndRetainsStoredFiles() {
        var first = page("first", "one", null);
        var second = page("second", "two", first.refId());
        chat.enableRecall(scope, second.refId());
        chat.linkReply(scope, "second", "run", card(second));
        var other = new Scope("t", "owner", "app", "other");
        var another = chat.save(other, "first", 0, "report.txt", "text/plain", "file", "文档", new byte[] {1}, null);
        chat.forgetConversation("t2", "app", "chat");
        chat.forgetConversation("t", "app2", "chat");
        assertThat(chat.resolve(scope, first.refId())).isEqualTo(first);
        new TransactionTemplate(new JdbcTransactionManager(db)).executeWithoutResult(status -> {
            chat.forgetConversation("t", "app", "chat");
            assertThat(chat.recent(scope, 10)).isEmpty();
            status.setRollbackOnly();
        });
        assertThat(chat.recent(scope, 10)).containsExactly(second);
        chat.forgetConversation("t", "app", "chat");
        assertThat(chat.recent(scope, 10)).isEmpty();
        assertThat(chat.replies(scope, List.of("run"))).isEmpty();
        assertThatThrownBy(() -> chat.resolve(scope, first.refId())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> chat.ownerScope("t", "owner", second.refId())).isInstanceOf(IllegalArgumentException.class);
        assertThat(chat.resolve(other, another.refId())).isEqualTo(another);
        assertThat(files.get("t", "owner", second.artifactId()).status()).isEqualTo("READY");
        assertThat(page("first", "fresh", null).refId()).isNotEqualTo(first.refId());
    }

    @Test
    void keepsPinnedBytesSeparateFromRecallableLatestVersions() {
        String source = "<p>你好\n&lt;</p>";
        var first = page("turn", source, null);
        assertThat(first.refId()).isNotEqualTo(first.documentId()).isNotEqualTo(first.artifactId());
        assertThat(first.version()).isOne();
        assertThat(chat.recent(scope, 10)).isEmpty();
        chat.enableRecall(scope, first.refId());
        assertThat(chat.recent(scope, 10)).containsExactly(first);
        var next = page("edit", "v2", first.refId());
        assertThat(next.documentId()).isEqualTo(first.documentId());
        assertThat(next.version()).isEqualTo(2);
        assertThat(chat.recent(scope, 10)).isEmpty();
        assertThat(chat.recalledVersions(scope, next.refId())).containsExactly(first);
        chat.enableRecall(scope, next.refId());
        chat.enableRecall(scope, next.refId());
        assertThat(chat.recent(scope, 10)).containsExactly(next);
        assertThat(chat.versions(scope, first.refId())).containsExactly(next, first);
        assertThat(chat.readText(scope, next.refId(), 2)).isEqualTo("v2");
        assertThat(chat.readText(scope, first.refId(), (int) first.byteSize())).isEqualTo(source);
        assertThatThrownBy(() -> chat.readText(scope, first.refId(), source.length()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page("stale", "v3", first.refId())).isInstanceOf(VersionConflictException.class);
        assertThat(page("edit", "v2", first.refId())).isEqualTo(next);
        assertThatThrownBy(() -> page("edit", "different", first.refId())).isInstanceOf(IllegalArgumentException.class);
        assertThat(objects).hasSize(2);
    }

    @Test
    void remembersOnlyEnabledVersionsEvenIfNewerRevisionsAreVisibleInHistory() {
        var notInMemory = page("private", "v1", null);
        var visible = page("remember", "v2", notInMemory.refId());
        chat.enableRecall(scope, visible.refId());
        assertThat(chat.recent(scope, 32)).containsExactly(visible);
        assertThat(chat.versions(scope, visible.refId())).containsExactly(visible, notInMemory);
        assertThat(chat.recalledVersions(scope, visible.refId())).containsExactly(visible);
    }

    @Test
    void enforcesAllScopeComponentsIncludingForEditsAndRecall() {
        Ref first = page("turn", "page", null);
        for (Scope other : List.of(
                new Scope("t2", "owner", "app", "chat"), new Scope("t", "other", "app", "chat"),
                new Scope("t", "owner", "app2", "chat"), new Scope("t", "owner", "app", "other"))) {
            assertThatThrownBy(() -> chat.resolve(other, first.refId())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> chat.enableRecall(other, first.refId())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> chat.versions(other, first.refId())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> chat.readText(other, first.refId(), 10)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> chat.save(other, "edit", 0, "f", "text/plain", "file",
                    "Title", new byte[] {1}, first.refId())).isInstanceOf(IllegalArgumentException.class);
            assertThat(chat.recent(other, 10)).isEmpty();
        }
        assertThat(chat.ownerScope("t", "owner", first.refId())).isEqualTo(scope);
        assertThatThrownBy(() -> chat.ownerScope("t", "other", first.refId())).isInstanceOf(IllegalArgumentException.class);
        assertThat(objects).hasSize(1);
    }

    @Test
    void reusesReadyToolFilesAndRejectsOtherConversationsIncompleteTransfersAndInvalidUtf8() {
        files.configureApplications((tenant, appId) -> "code-" + appId);
        var ready = files.storeBytes("t", "owner", "chat", "tool", "report", "report.pdf", "application/pdf",
                new byte[] {(byte) 0xff}, new ArtifactService.LocalOrigin("app", "exec", null, null));
        var ref = chat.bind(scope, "turn", 0, ready.artifactId());
        assertThat(ref.artifactId()).isEqualTo(ready.artifactId());
        assertThat(ref.renderer()).isEqualTo("file");
        assertThat(chat.bind(scope, "turn", 0, ready.artifactId())).isEqualTo(ref);
        assertThatThrownBy(() -> chat.readText(scope, ref.refId(), 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> chat.bind(new Scope("t", "owner", "app", "other"), "turn", 0, ready.artifactId()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> chat.bind(new Scope("t", "owner", "other", "chat"), "turn", 0, ready.artifactId()))
                .isInstanceOf(IllegalArgumentException.class);
        var pending = files.register("t", "owner", "chat", "next", "run", "node", "tool", "0",
                "report", "report.pdf", "application/pdf", "data:application/pdf;base64,YQ==", "app");
        assertThatThrownBy(() -> chat.bind(scope, "turn", 1, pending.id())).isInstanceOf(IllegalArgumentException.class);
        assertThat(objects).hasSize(1);
    }

    @Test
    void aStoredHtmlToolResultCanBeRevisedWithoutUploadingTheFirstVersionAgain() {
        var toolPage = files.storeBytes("t", "owner", "chat", "tool", "网页", "page.html", "text/html",
                "v1".getBytes(UTF_8), new ArtifactService.LocalOrigin("app", "exec", null, null));
        var first = chat.bind(scope, "turn", 0, toolPage.artifactId());
        assertThat(first.renderer()).isEqualTo("html");
        var next = page("revision", "v2", first.refId());
        assertThat(chat.versions(scope, first.refId())).containsExactly(next, first);
        assertThat(objects).hasSize(2);
    }

    @Test
    void rollsBackUnpublishedFilesAndRetriesCleanlyInsideAnOuterTransaction() {
        fail = true;
        assertThatThrownBy(() -> page("turn", "one", null)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_artifact_ref", Integer.class)).isZero();
        fail = false;
        new TransactionTemplate(new JdbcTransactionManager(db)).executeWithoutResult(status -> {
            var ref = page("turn", "one", null);
            assertThat(page("turn", "one", null)).isEqualTo(ref);
            chat.enableRecall(scope, ref.refId());
        });
        assertThat(chat.recent(scope, 10)).hasSize(1);
        assertThat(objects).hasSize(1);
    }

    @Test
    void concurrentReplaysAndRacingEditsReserveOnlyOneObjectPerVersion() throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = new ArrayList<Future<Ref>>();
            for (int i = 0; i < 8; i++) calls.add(pool.submit(() -> page("turn", "one", null)));
            Ref first = calls.getFirst().get();
            for (var call : calls) assertThat(call.get()).isEqualTo(first);
            calls.clear();
            for (int i = 0; i < 8; i++) {
                String edit = "edit-" + i;
                calls.add(pool.submit(() -> page(edit, edit, first.refId())));
            }
            int winners = 0;
            for (var call : calls) {
                try {
                    assertThat(call.get().version()).isEqualTo(2);
                    winners++;
                } catch (ExecutionException conflict) {
                    assertThat(conflict.getCause()).isInstanceOf(VersionConflictException.class);
                }
            }
            assertThat(winners).isOne();
            assertThat(objects).hasSize(2);
        }
    }
}
