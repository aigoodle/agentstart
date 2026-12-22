package io.aigoodle.artifact;

import static org.assertj.core.api.Assertions.*;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class DigitalHumanMaterialLibraryTest {
    private final DriverManagerDataSource source =
            new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
    private final ResourceDatabasePopulator schema =
            new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql"));
    private final ArtifactService artifacts =
            new ArtifactService(new JdbcTemplate(source), new ArtifactServiceTest.Store(), new ArtifactDownloader(100));
    private final DigitalHumanMaterialLibrary library = new DigitalHumanMaterialLibrary(source, artifacts);

    @BeforeEach
    void setup() {
        schema.execute(source);
    }

    private String register(String mime) {
        return artifacts
                .register(
                        "t",
                        "u",
                        "chat",
                        UUID.randomUUID().toString(),
                        null,
                        null,
                        "test",
                        "0",
                        "original",
                        "image.png",
                        mime,
                        "data:" + mime + ";base64,aGVsbG8=")
                .id();
    }

    @Test
    void labelsPersistIndependentlyOfOriginalArtifactsAndSupportLiteralSearchAndPaging() {
        var first = register("image/png");
        var second = register("image/webp");
        artifacts.transferDue();
        var saved = library.save("t", "u", first, "  主播  ");
        assertThat(saved.name()).isEqualTo("主播");
        var renamed = library.save("t", "u", first, "A_100% 主播");
        assertThat(renamed.createdAt()).isEqualTo(saved.createdAt());
        library.save("t", "u", second, "AB1000");
        schema.execute(source);
        var restored = new DigitalHumanMaterialLibrary(source, artifacts);
        assertThat(restored.list("t", "u", 100, 0, "a_100%")).containsExactly(renamed);
        var all = restored.list("t", "u", 100, 0, "");
        assertThat(all).hasSize(2);
        assertThat(restored.list("t", "u", 1, 1, null)).containsExactly(all.getLast());
        restored.remove("t", "u", first);
        restored.remove("t", "u", first);
        assertThat(restored.list("t", "u", 100, 0, "")).hasSize(1);
        assertThat(artifacts.get("t", "u", first).title()).isEqualTo("original");
        assertThat(artifacts.file("t", "u", first).status()).isEqualTo("READY");
    }

    @Test
    void savesOnlyOwnedReadyImagesAndIsolatesTenantsAndUsers() {
        var photo = register("image/jpeg");
        var video = register("video/mp4");
        var svg = register("image/svg+xml");
        assertThatIllegalArgumentException().isThrownBy(() -> library.save("t", "u", photo, "pending"));
        artifacts.transferDue();
        assertThatIllegalArgumentException().isThrownBy(() -> library.save("t", "u", video, "video"));
        assertThatIllegalArgumentException().isThrownBy(() -> library.save("t", "u", svg, "svg"));
        assertThatIllegalArgumentException().isThrownBy(() -> library.save("t", "u", photo, "  "));
        assertThatIllegalArgumentException().isThrownBy(() -> library.save("t", "u", photo, "a".repeat(81)));
        assertThatIllegalArgumentException().isThrownBy(() -> library.list("t", null, 100, 0, ""));
        var saved = library.save("t", "u", photo, "photo");
        assertThatIllegalArgumentException().isThrownBy(() -> library.save("t", "other", photo, "invalid"));
        assertThatIllegalArgumentException().isThrownBy(() -> library.save("other", "u", photo, "invalid"));
        assertThat(library.list("t", "other", 100, 0, "")).isEmpty();
        assertThat(library.list("other", "u", 100, 0, "")).isEmpty();
        library.remove("other", "u", photo);
        library.remove("t", "other", photo);
        assertThat(library.list("t", "u", 100, 0, "")).containsExactly(saved);
    }

    @Test
    void concurrentSavesCreateOnlyOneEntry() throws Exception {
        var photo = register("image/jpeg");
        artifacts.transferDue();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var saves = new ArrayList<Future<DigitalHumanMaterialLibrary.Material>>();
            for (int i = 0; i < 10; i++) saves.add(executor.submit(() -> library.save("t", "u", photo, "photo")));
            for (var save : saves) assertThat(save.get().artifactId()).isEqualTo(photo);
        }
        assertThat(library.list("t", "u", 100, 0, "")).hasSize(1);
    }
}
