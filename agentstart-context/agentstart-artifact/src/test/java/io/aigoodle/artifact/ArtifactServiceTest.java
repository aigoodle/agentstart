package io.aigoodle.artifact;

import static org.assertj.core.api.Assertions.*;

import java.net.URI;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class ArtifactServiceTest {
    JdbcTemplate jdbc;
    ArtifactService service;
    Store store;

    static class Store implements ArtifactObjectStore {
        boolean fail;
        int uploads;
        byte[] bytes;

        public Stored put(String key, String mime, Path path) throws Exception {
            uploads++;
            if (fail) throw new java.io.IOException("unavailable");
            bytes = Files.readAllBytes(path);
            return new Stored("private", key, bytes.length);
        }

        public String signedUrl(String bucket, String key, String filename, boolean download) {
            return "https://objects.example/" + key + "?download=" + download;
        }
    }

    @BeforeEach
    void init() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(source);
        jdbc = new JdbcTemplate(source);
        store = new Store();
        service = new ArtifactService(jdbc, store, new ArtifactDownloader(100));
    }

    Artifact add(
            String tenant,
            String owner,
            String conversation,
            String execution,
            String slot,
            String mime,
            String filename) {
        return service.register(
                tenant,
                owner,
                conversation,
                execution,
                "run",
                "node",
                "test.plugin",
                slot,
                "测试成果",
                filename,
                mime,
                "data:" + mime + ";base64,aGVsbG8=");
    }

    @Test
    void groupsFilesAndDeduplicatesAcrossRepeatedQueries() {
        var first = add("t", "u", "chat", "exec", "0", "image/png", "image.png");
        assertThat(add("t", "u", "chat", "exec", "0", "image/png", "image.png").id())
                .isEqualTo(first.id());
        add("t", "u", "chat", "exec", "1", "video/mp4", "episode.mp4");
        assertThat(service.list("t", "u", 100, 0)).hasSize(2).allMatch(a -> a.conversationId()
                .equals("chat"));
        assertThat(service.list("t", "u", 100, 0))
                .extracting(Artifact::kind)
                .containsExactlyInAnyOrder("image", "video");
        service.transferDue();
        service.transferDue();
        assertThat(store.uploads).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT source_url FROM generated_artifact WHERE id=?", String.class, first.id()))
                .isEmpty();
        assertThat(store.bytes).isEqualTo("hello".getBytes());
        assertThat(service.get("t", "u", first.id()).status()).isEqualTo("READY");
        assertThat(service.url("t", "u", first.id(), false)).contains("download=false");
    }

    @Test
    void isolatesTenantAndOwnerForListReadRetryAndDownload() {
        var a = add("t", "u", "chat", "e", "0", "application/pdf", "a.pdf");
        for (var identity : List.of(List.of("other", "u"), List.of("t", "other"))) {
            assertThat(service.list(identity.get(0), identity.get(1), 100, 0)).isEmpty();
            assertThatThrownBy(() -> service.get(identity.get(0), identity.get(1), a.id()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.retry(identity.get(0), identity.get(1), a.id()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.url(identity.get(0), identity.get(1), a.id(), true))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void retriesTransferWithoutRegeneratingAndRecoversExpiredLease() {
        var a = add("t", "u", null, "e", "0", "video/mp4", "a.mp4");
        store.fail = true;
        for (int i = 0; i < 5; i++) {
            jdbc.update("UPDATE generated_artifact SET next_attempt=0");
            service.transferDue();
        }
        assertThat(service.get("t", "u", a.id()).status()).isEqualTo("FAILED");
        assertThatThrownBy(() -> service.url("t", "u", a.id(), false)).isInstanceOf(IllegalStateException.class);
        service.retry("t", "u", a.id());
        store.fail = false;
        jdbc.update("UPDATE generated_artifact SET status='TRANSFERRING',next_attempt=0");
        service.transferDue();
        assertThat(service.get("t", "u", a.id()).status()).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM generated_artifact", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void activeLeasePreventsDuplicateTransfer() {
        add("t", "u", "c", "e", "0", "text/plain", "a.txt");
        jdbc.update(
                "UPDATE generated_artifact SET status='TRANSFERRING',next_attempt=?",
                System.currentTimeMillis() + 60000);
        service.transferDue();
        assertThat(store.uploads).isZero();
    }

    @Test
    void officeFilesDownloadAndMimeTypesClassify() {
        assertThat(ArtifactService.kind("application/octet-stream", "a.xlsx")).isEqualTo("spreadsheet");
        assertThat(ArtifactService.kind("text/plain", "a.md")).isEqualTo("document");
        assertThat(ArtifactService.kind("image/svg+xml", "unsafe.svg")).isEqualTo("file");
        var a = add("t", "u", "c", "e", "0", "text/html", "unsafe.html");
        service.transferDue();
        assertThat(service.url("t", "u", a.id(), false)).endsWith("download=true");
    }

    @Test
    void rejectsUnsafeSourcesAndOversizedDownloads() throws Exception {
        for (String url : List.of(
                "http://example.com/a",
                "https://127.0.0.1/a",
                "https://[::1]/a",
                "https://169.254.169.254/a",
                "https://localhost/a"))
            assertThatThrownBy(() -> ArtifactDownloader.validate(URI.create(url)))
                    .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> new ArtifactDownloader(2).fetch("data:text/plain;base64,aGVsbG8="))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> add("t", null, "c", "e", "0", "image/png", "a.png"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void paginationHasStableBounds() {
        for (int i = 0; i < 4; i++) add("t", "u", "c", "e", "" + i, "image/png", "a.png");
        assertThat(service.list("t", "u", 2, 2)).hasSize(2);
        assertThat(service.list("t", "u", 2, 4)).isEmpty();
    }
}
