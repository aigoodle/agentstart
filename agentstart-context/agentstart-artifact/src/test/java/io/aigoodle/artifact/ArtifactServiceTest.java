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
        boolean direct;
        boolean publicImages;
        int directRequests;
        int uploads;
        byte[] bytes;

        public Stored put(String key, String mime, Path path) throws Exception {
            uploads++;
            if (fail) throw new java.io.IOException("unavailable");
            bytes = Files.readAllBytes(path);
            return new Stored(
                    "private",
                    key,
                    bytes.length,
                    "cos",
                    "https://images-1250000000.cos.ap-guangzhou.myqcloud.com/" + key);
        }

        @Override
        public String publicUrl(String bucket, String key, String mimeType) {
            return publicImages && mimeType.startsWith("image/")
                    ? "https://images-1250000000.cos.ap-guangzhou.myqcloud.com/" + key
                    : null;
        }

        @Override
        public String browserUrl(String bucket, String key, String filename, boolean download) {
            directRequests++;
            return direct ? "https://as-cos.igoodidea.com/" + key + "?download=" + download : null;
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
    void snowflakeIdsRemainStableAcrossConcurrentRegistrationAndReceiptRecovery() throws Exception {
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var calls = new ArrayList<java.util.concurrent.Future<String>>();
            for (int i = 0; i < 20; i++)
                calls.add(executor.submit(() -> add("t", "u", "chat", "snowflake", "0", "image/png", "image.png")
                        .id()));
            var ids = new HashSet<String>();
            for (var call : calls) ids.add(call.get());
            assertThat(ids).hasSize(1);
            String id = ids.iterator().next();
            assertThat(id).matches("[1-9][0-9]{0,18}");
            assertThat(Long.parseLong(id)).isPositive();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM generated_artifact", Integer.class))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT dedup_key FROM generated_artifact WHERE id=?", String.class, id))
                    .hasSize(64);
        }
        service.rememberGeneration("t", "u", "snowflake", "plugin:v1", "request-hash", "original");
        service.rememberGeneration("t", "u", "snowflake", "plugin:v1", "request-hash", "duplicate");
        assertThat(jdbc.queryForObject("SELECT id FROM artifact_generation", String.class))
                .matches("[1-9][0-9]{0,18}");
        assertThat(service.generation("t", "u", "snowflake", "plugin:v1", "request-hash"))
                .isEqualTo("original");
        service.finishGeneration("t", "u", "snowflake", "plugin:v1", "compact");
        assertThat(service.generation("t", "u", "snowflake", "plugin:v1", "request-hash"))
                .isEqualTo("compact");
    }

    @Test
    void upgradesOldHashPrimaryKeysWithoutChangingReferencesOrRepeatingGeneration() {
        var artifact = add("t", "u", "chat", "legacy-upgrade", "0", "image/png", "image.png");
        String oldId =
                jdbc.queryForObject("SELECT dedup_key FROM generated_artifact WHERE id=?", String.class, artifact.id());
        jdbc.update("UPDATE generated_artifact SET id=dedup_key,dedup_key=NULL WHERE id=?", artifact.id());
        service.rememberGeneration("t", "u", "legacy-upgrade", "plugin:v1", "request-hash", "saved");
        jdbc.update("UPDATE artifact_generation SET id=dedup_key,dedup_key=NULL");
        new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(jdbc.getDataSource());
        assertThat(add("t", "u", "chat", "legacy-upgrade", "0", "image/png", "image.png")
                        .id())
                .isEqualTo(oldId);
        assertThat(service.generation("t", "u", "legacy-upgrade", "plugin:v1", "request-hash"))
                .isEqualTo("saved");
        service.finishGeneration("t", "u", "legacy-upgrade", "plugin:v1", "updated");
        assertThat(service.generation("t", "u", "legacy-upgrade", "plugin:v1", "request-hash"))
                .isEqualTo("updated");
        service.transferDue();
        assertThat(service.file("t", "u", oldId).artifactId()).isEqualTo(oldId);
        assertThat(ArtifactService.referenceId("/agent-start/artifacts/" + oldId + "/content"))
                .isEqualTo(oldId);
    }

    @Test
    void publicImagesUseDurableUnsignedUrlsWhileModelReferenceOwnershipIsStillChecked() {
        var image = add("t", "u", "chat", "public-image", "0", "image/png", "image.png");
        var video = add("t", "u", "chat", "private-video", "0", "video/mp4", "video.mp4");
        service.transferDue();
        store.publicImages = true;
        String url = service.file("t", "u", image.id()).url();
        assertThat(service.accessUrl("t", "u", image.id(), false))
                .isEqualTo(url)
                .doesNotContain("?");
        assertThat(service.providerUrl("t", "u", image.id())).isEqualTo(url);
        assertThat(service.providerUrl("t", "u", video.id())).contains("?download=false");
        assertThatThrownBy(() -> service.providerUrl("t", "other", image.id()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void groupsByCatalogApplicationAndShanghaiRegistrationDateWithStableUuidKeys() {
        service.configureApplications((tenant, id) -> {
            assertThat(tenant).isEqualTo("t");
            assertThat(id).isEqualTo("app-id");
            return "text2image";
        });
        var image = service.register(
                "t",
                "u",
                "chat",
                "layout",
                "r",
                "n",
                "plugin.image",
                "0",
                "title",
                "output.bin",
                "image/png",
                "data:image/png;base64,aGVsbG8=",
                "app-id");
        var row = jdbc.queryForMap(
                "SELECT app_code,object_key,created_at FROM generated_artifact WHERE id=?", image.id());
        var date = java.time.Instant.ofEpochMilli(((Number) row.get("created_at")).longValue())
                .atZone(java.time.ZoneId.of("Asia/Shanghai"))
                .toLocalDate();
        String key = (String) row.get("object_key");
        assertThat(row.get("app_code")).isEqualTo("text2image");
        assertThat(key).startsWith("artifacts/text2image/" + date + "/").endsWith(".png");
        assertThat(UUID.fromString(key.substring(key.lastIndexOf('/') + 1, key.length() - 4))
                        .version())
                .isEqualTo(4);
        // Duplicate registration and failed transfers retain the original UUID and date folder.
        service.register(
                "t",
                "u",
                "chat",
                "layout",
                "r",
                "n",
                "plugin.image",
                "0",
                "title",
                "different.png",
                "image/png",
                "data:image/png;base64,aGVsbG8=",
                "app-id");
        store.fail = true;
        service.transferDue();
        assertThat(jdbc.queryForObject(
                        "SELECT object_key FROM generated_artifact WHERE id=?", String.class, image.id()))
                .isEqualTo(key);
        store.fail = false;
        jdbc.update("UPDATE generated_artifact SET next_attempt=0 WHERE id=?", image.id());
        service.transferDue();
        assertThat(service.file("t", "u", image.id()).url()).endsWith(key);
        var video = service.register(
                "t",
                "u",
                "chat",
                "layout",
                "r",
                "n",
                "plugin.video",
                "1",
                "title",
                "output.bin",
                "video/mp4",
                "data:video/mp4;base64,aGVsbG8=",
                "app-id");
        assertThat(jdbc.queryForObject(
                        "SELECT object_key FROM generated_artifact WHERE id=?", String.class, video.id()))
                .startsWith("artifacts/text2image/" + date + "/")
                .endsWith(".mp4");
        var document = add("t", "u", "chat", "doc-layout", "0", "application/octet-stream", "REPORT.DOCX");
        assertThat(jdbc.queryForObject(
                        "SELECT object_key FROM generated_artifact WHERE id=?", String.class, document.id()))
                .startsWith("artifacts/unassigned/" + date + "/")
                .endsWith(".docx");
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
        assertThat(jdbc.queryForObject(
                        "SELECT storage_provider FROM generated_artifact WHERE id=?", String.class, first.id()))
                .isEqualTo("cos");
        assertThat(jdbc.queryForObject(
                        "SELECT object_url FROM generated_artifact WHERE id=?", String.class, first.id()))
                .isEqualTo("https://images-1250000000.cos.ap-guangzhou.myqcloud.com/"
                        + jdbc.queryForObject(
                                "SELECT object_key FROM generated_artifact WHERE id=?", String.class, first.id()));
        assertThat(store.bytes).isEqualTo("hello".getBytes());
        assertThat(service.get("t", "u", first.id()).status()).isEqualTo("READY");
        assertThat(service.url("t", "u", first.id(), false)).contains("download=false");
    }

    @Test
    void browserLinksUseTheCustomDomainAfterOwnerAuthorizationAndKeepDurableReferences() {
        var image = add("t", "u", "chat", "image", "0", "image/png", "image.png");
        var video = add("t", "u", "chat", "video", "0", "video/mp4", "video.mp4");
        var html = add("t", "u", "chat", "html", "0", "text/html", "unsafe.html");
        service.transferDue();
        assertThat(service.accessUrl("t", "u", image.id(), false)).contains("/content?ticket=");
        store.direct = true;
        store.directRequests = 0;
        assertThatThrownBy(() -> service.accessUrl("t", "other", image.id(), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.directRequests).isZero();
        for (var media : List.of(image, video)) {
            assertThat(service.accessUrl("t", "u", media.id(), false))
                    .startsWith("https://as-cos.igoodidea.com/artifacts/unassigned/")
                    .endsWith("download=false");
            assertThat(service.accessUrl("t", "u", media.id(), true)).endsWith("download=true");
            assertThat(service.file("t", "u", media.id()).url())
                    .isEqualTo(jdbc.queryForObject(
                            "SELECT object_url FROM generated_artifact WHERE id=?", String.class, media.id()));
        }
        assertThat(service.accessUrl("t", "u", html.id(), false)).endsWith("download=true");
    }

    @Test
    void returnsStoredObjectAddressesAndResolvesOnlyOwnedFiles() {
        var image = add("t", "u", "chat", "object-url", "0", "image/png", "image.png");
        assertThatThrownBy(() -> service.file("t", "u", image.id())).isInstanceOf(IllegalStateException.class);
        service.transferDue();
        var file = service.file("t", "u", image.id());
        assertThat(file.url())
                .startsWith("https://images-1250000000.cos.ap-guangzhou.myqcloud.com/artifacts/unassigned/");
        assertThat(file.previewUrl()).isEqualTo(file.url());
        assertThat(file.downloadUrl()).isEqualTo(file.url());
        assertThat(service.resolveId("t", "u", file.url())).isEqualTo(image.id());
        assertThat(service.resolveId("t", "u", file.url() + "?sign=expired")).isEqualTo(image.id());
        assertThat(service.resolveId("t", "other", file.url())).isNull();
        assertThat(service.resolveId("other", "u", file.url())).isNull();
        assertThat(service.resolveId("t", "u", "https://foreign.example/artifacts/" + image.id()))
                .isNull();
        assertThat(service.resolveProviderReferences("t", "u", file.url()))
                .isEqualTo(service.providerUrl("t", "u", image.id()));
        // A proxy-only storage implementation still issues an application ticket, never ?ticket on an object URL.
        assertThat(service.accessUrl("t", "u", image.id(), false))
                .startsWith("/agent-start/artifacts/")
                .contains("/content?ticket=");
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
    void upgradesExistingMinioRowsIdempotently() {
        var a = add("t", "u", "chat", "e", "0", "image/png", "a.png");
        jdbc.execute("ALTER TABLE generated_artifact DROP COLUMN storage_provider");
        jdbc.execute("ALTER TABLE generated_artifact DROP COLUMN object_url");
        var populator = new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql"));
        populator.execute(jdbc.getDataSource());
        populator.execute(jdbc.getDataSource());
        assertThat(jdbc.queryForObject(
                        "SELECT storage_provider FROM generated_artifact WHERE id=?", String.class, a.id()))
                .isEqualTo("minio");
        assertThat(service.get("t", "u", a.id()).status()).isEqualTo("PENDING");
    }

    @Test
    void paginationHasStableBounds() {
        for (int i = 0; i < 4; i++) add("t", "u", "c", "e", "" + i, "image/png", "a.png");
        assertThat(service.list("t", "u", 2, 2)).hasSize(2);
        assertThat(service.list("t", "u", 2, 4)).isEmpty();
    }
}
