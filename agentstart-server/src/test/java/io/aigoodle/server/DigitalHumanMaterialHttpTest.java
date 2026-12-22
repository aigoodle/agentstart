package io.aigoodle.server;

import io.aigoodle.artifact.ArtifactService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:portrait;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=portrait-integration-test-secret",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/portrait-http-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false",
            "spring-agent.artifacts.transfer-delay-ms=600000"
        })
@Import(ArtifactHttpIntegrationTest.Storage.class)
@AutoConfigureWebTestClient
class DigitalHumanMaterialHttpTest {
    @Autowired
    WebTestClient client;

    @Autowired
    ArtifactService artifacts;

    @Test
    void captionsAreArchivedAsANewMp4(@TempDir Path directory) throws Exception {
        var ffmpeg = Path.of(System.getenv().getOrDefault("DIGITAL_HUMAN_FFMPEG", ".local/bin/ffmpeg"));
        Assumptions.assumeTrue(Files.isExecutable(ffmpeg));
        var input = directory.resolve("sample.mp4");
        var process = new ProcessBuilder(ffmpeg.toString(), "-loglevel", "error", "-f", "lavfi", "-i",
                "color=blue:s=240x320:d=1", "-c:v", "libx264", input.toString()).start();
        try {
            org.assertj.core.api.Assertions.assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
            org.assertj.core.api.Assertions.assertThat(process.exitValue()).isZero();
        } finally {
            process.destroyForcibly();
        }
        var response = client.post().uri("/agent-start/digital-human/video?filename=sample.mp4")
                .header("Content-Type", "video/mp4")
                .bodyValue(Files.readAllBytes(input)).exchange().expectStatus().isOk()
                .expectBody(Map.class).returnResult().getResponseBody();
        var id = ((Map<?, ?>) response.get("data")).get("artifactId");
        client.post().uri("/agent-start/digital-human/video/{id}/captions", id)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"headline":"标题","style":{"fontSize":48,"bottom":16,"color":"#ffffff","background":"transparent","stroke":true},
                         "cues":[{"text":"你好","startFraction":0,"endFraction":1}]}
                        """)
                .exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.data.status").isEqualTo("READY")
                .jsonPath("$.data.mimeType").isEqualTo("video/mp4")
                .jsonPath("$.data.artifactId").value(value -> org.assertj.core.api.Assertions.assertThat(value).isNotEqualTo(id));
    }

    @Test
    void captionEndpointRejectsInvalidTimeRanges() {
        client.post().uri("/agent-start/digital-human/video/123/captions")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"headline":"","style":{"fontSize":48,"bottom":16,"color":"#ffffff","background":"transparent","stroke":true},
                         "cues":[{"text":"hello","startFraction":0,"endFraction":2}]}
                        """)
                .exchange().expectStatus().isBadRequest();
    }

    @Test
    void videoUploadRequiresMatchingContainerAndArchivesRawBytes() {
        String endpoint = "/agent-start/digital-human/video?filename=original.mp4";
        byte[] header = java.util.HexFormat.of().parseHex("000000186674797069736f6d00000200");
        client.post().uri(endpoint).header("Content-Type","video/webm")
                .bodyValue(header).exchange().expectStatus().isBadRequest();
        client.post().uri(endpoint).header("Content-Type","video/mp4")
                .bodyValue(header).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.data.kind").isEqualTo("video")
                .jsonPath("$.data.status").isEqualTo("READY")
                .jsonPath("$.data.filename").isEqualTo("original.mp4");
    }

    @Test
    void addSearchAndRemovePortraitWithoutDeletingOriginal() {
        var file = artifacts.register(
                "default",
                "demo-user",
                "portrait",
                "portrait",
                null,
                null,
                "test",
                "0",
                "Original",
                "image.png",
                "image/png",
                "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFAAH/VscvDQAAAABJRU5ErkJggg==");
        artifacts.transferDue();
        String library = "/agent-start/digital-human/materials";
        String item = library + "/" + file.id();
        client.put()
                .uri(item)
                .bodyValue(Map.of("name", "  "))
                .exchange()
                .expectStatus()
                .isBadRequest();
        client.put()
                .uri(item)
                .bodyValue(Map.of("name", "旅行主播"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.artifactId")
                .isEqualTo(file.id());
        client.get()
                .uri(library + "?limit=12&offset=0&q=旅行")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data[0].name")
                .isEqualTo("旅行主播")
                .jsonPath("$.data[0].url")
                .doesNotExist();
        client.delete().uri(item).exchange().expectStatus().isOk();
        client.get()
                .uri(library)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data")
                .isEmpty();
        client.get()
                .uri("/agent-start/artifacts/" + file.id() + "/file")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.status")
                .isEqualTo("READY");
    }
}
