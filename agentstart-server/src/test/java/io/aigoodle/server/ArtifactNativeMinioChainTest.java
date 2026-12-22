package io.aigoodle.server;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.artifact.*;
import io.aigoodle.common.context.*;
import io.aigoodle.model.image.*;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.*;
import io.aigoodle.plugin.video.VideoTaskService;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.service.*;
import io.minio.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.*;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Real native plugins + durable workflow + real MinIO; only the chargeable vendor model boundary is mocked. */
@SpringBootTest(
        classes = GoodleServerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:nativeartifactchain;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=native-chain-test-secret",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/artifact-native-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false",
            "spring-agent.artifacts.transfer-delay-ms=600000"
        })
@Import(ArtifactNativeMinioChainTest.Models.class)
@AutoConfigureWebTestClient
@EnabledIfEnvironmentVariable(named = "ARTIFACT_TEST_MINIO_ENDPOINT", matches = ".+")
class ArtifactNativeMinioChainTest {
    static final String BUCKET = "artifact-chain-test-" + UUID.randomUUID();
    static final AtomicInteger IMAGES = new AtomicInteger(), VIDEOS = new AtomicInteger();
    static final Path ROOT = Path.of(System.getProperty("maven.multiModuleProjectDirectory", ".."))
            .toAbsolutePath();

    static byte[] image() throws Exception {
        return Files.readAllBytes(ROOT.resolve("frontend/react-antdx-chat/modules/studio/src/assets/campaign.png"));
    }

    static byte[] video() throws Exception {
        return Files.readAllBytes(
                ROOT.resolve("frontend/react-antdx-chat/apps/workbench/public/demo/citrus-motion-5.mp4"));
    }

    static String data(String mime, byte[] bytes) {
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    static MinioClient client() {
        return MinioClient.builder()
                .endpoint(System.getenv("ARTIFACT_TEST_MINIO_ENDPOINT"))
                .credentials(
                        System.getenv("ARTIFACT_TEST_MINIO_ACCESS_KEY"),
                        System.getenv("ARTIFACT_TEST_MINIO_SECRET_KEY"))
                .build();
    }

    @TestConfiguration
    static class Models {
        @Bean
        ArtifactObjectStore realObjects() throws Exception {
            try (var client = client()) {
                client.makeBucket(MakeBucketArgs.builder().bucket(BUCKET).build());
            }
            return new MinioArtifactObjectStore(
                    System.getenv("ARTIFACT_TEST_MINIO_ENDPOINT"),
                    System.getenv("ARTIFACT_TEST_MINIO_ACCESS_KEY"),
                    System.getenv("ARTIFACT_TEST_MINIO_SECRET_KEY"),
                    BUCKET);
        }

        @Bean
        @Primary
        ImageModelService testImages() throws Exception {
            var models = mock(ImageModelService.class);
            var model = mock(ImageModel.class);
            var endpoint = ModelEndpoint.builder()
                    .id("test-image")
                    .modelName("test-image")
                    .build();
            when(models.resolve(anyString(), anyMap())).thenReturn(endpoint);
            when(models.create(endpoint)).thenReturn(model);
            String url = data("image/png", image());
            when(model.generate(anyString(), anyList(), anyMap())).thenAnswer(invocation -> {
                IMAGES.incrementAndGet();
                return Map.of("images", List.of(Map.of("url", url, "size", "941x1672")), "imageUrl", url);
            });
            return models;
        }

        @Bean
        @Primary
        VideoModelService testVideos() throws Exception {
            var models = mock(VideoModelService.class);
            var model = mock(VideoModel.class);
            var endpoint = ModelEndpoint.builder()
                    .id("test-video")
                    .modelName("test-video")
                    .build();
            when(models.resolve(anyString(), anyMap())).thenReturn(endpoint);
            when(models.create(any())).thenReturn(model);
            when(model.maxPromptLength()).thenReturn(10000);
            when(model.parameterSchema())
                    .thenReturn(Map.of("type", "object", "properties", Map.of("image_url", Map.of("type", "string"))));
            when(model.submit(any())).thenAnswer(invocation -> {
                VIDEOS.incrementAndGet();
                var request = invocation.getArgument(0, VideoRequest.class);
                String ref = request.parameters().get("image_url").toString();
                assertThat(ref.contains("X-Amz-Signature")).isTrue();
                assertThat(ref.startsWith("/agent-start")).isFalse();
                return "test-video-task";
            });
            when(model.query(any()))
                    .thenReturn(
                            new VideoResult(VideoResult.Status.SUCCEEDED, data("video/mp4", video()), null, Map.of()));
            return models;
        }
    }

    @Autowired
    PersistentWorkflowRunner runner;

    @Autowired
    WorkflowCheckpointStore checkpoints;

    @Autowired
    ArtifactService artifacts;

    @Autowired
    VideoTaskService videos;

    @Autowired
    WebTestClient http;

    @AfterAll
    static void cleanup() throws Exception {
        try (var client = client()) {
            for (var result : client.listObjects(
                    ListObjectsArgs.builder().bucket(BUCKET).recursive(true).build()))
                client.removeObject(RemoveObjectArgs.builder()
                        .bucket(BUCKET)
                        .object(result.get().objectName())
                        .build());
            client.removeBucket(RemoveBucketArgs.builder().bucket(BUCKET).build());
        }
    }

    @Test
    void nativeImageToVideoWaitsForPrivateStorageAndPublishesOnlyOwnReferences() throws Exception {
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("image", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.image")
                .with("actionId", "generate")
                .with("inputs", Map.of("prompt", "Test image", "model", Map.of("modelId", "test-image"))));
        graph.addNode(NodeDef.of("video", NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", "media.video")
                .with("actionId", "generate")
                .with(
                        "inputs",
                        Map.of(
                                "prompt",
                                "Test video",
                                "model",
                                Map.of("modelId", "test-video"),
                                "parameters",
                                Map.of("image_url", "{{#image.files[0]#}}"))));
        graph.addNode(NodeDef.of("end", NodeType.END)
                .with(
                        "outputs",
                        Map.of(
                                "images",
                                "{{#image.images#}}",
                                "video",
                                "{{#video.video#}}",
                                "files",
                                "{{#video.files#}}")));
        graph.addEdge(EdgeDef.of("start", "image"));
        graph.addEdge(EdgeDef.of("image", "video"));
        graph.addEdge(EdgeDef.of("video", "end"));
        UserContextHolder.set(
                CurrentUser.builder().tenantId("default").userId("demo-user").build());
        WorkflowRunResult result;
        try {
            result = runner.start(
                    "default",
                    "native-artifact-test",
                    "v1",
                    graph,
                    Map.of(),
                    "native-artifact-conversation",
                    WorkflowRunOptions.defaults());
            assertThat(result.getStatus()).isEqualTo(WorkflowRunStatus.WAITING);
            assertThat(VIDEOS.get()).isZero();
            UserContextHolder.clear();
            for (int i = 0; i < 100 && result.getStatus() == WorkflowRunStatus.WAITING; i++) {
                artifacts.transferDue();
                videos.recover();
                Thread.sleep(100);
                result = runner.wakeSleep(checkpoints.require("default", result.getRunId()));
            }
        } finally {
            UserContextHolder.clear();
        }
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(IMAGES.get()).isEqualTo(1);
        assertThat(VIDEOS.get()).isEqualTo(1);
        String json = io.aigoodle.common.util.JsonUtils.toJson(result.getOutputs());
        assertThat(json)
                .contains("artifactId", System.getenv("ARTIFACT_TEST_MINIO_ENDPOINT"), BUCKET + "/artifacts/unassigned/")
                .doesNotContain("data:image/", "data:video/", "X-Amz-", "ticket=");
        var image = (Map<?, ?>) ((List<?>) result.output("images")).getFirst();
        var video = (Map<?, ?>) result.output("video");
        http = http.mutate()
                .responseTimeout(Duration.ofSeconds(30))
                .codecs(c -> c.defaultCodecs().maxInMemorySize(10000000))
                .build();
        String imageLink = artifacts.accessUrl(
                "default", "demo-user", image.get("artifactId").toString(), false);
        http.get()
                .uri(imageLink)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Content-Type", "image/png")
                .expectBody(byte[].class)
                .isEqualTo(image());
        String videoLink = artifacts.accessUrl(
                "default", "demo-user", video.get("artifactId").toString(), false);
        http.get()
                .uri(videoLink)
                .header("Range", "bytes=0-1023")
                .exchange()
                .expectStatus()
                .isEqualTo(206)
                .expectHeader()
                .valueEquals("Content-Range", "bytes 0-1023/" + video().length)
                .expectBody(byte[].class)
                .isEqualTo(Arrays.copyOf(video(), 1024));
        String download = artifacts.accessUrl(
                "default", "demo-user", video.get("artifactId").toString(), true);
        http.get()
                .uri(download)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .value("Content-Disposition", v -> assertThat(v).contains("attachment"))
                .expectBody(byte[].class)
                .isEqualTo(video());
    }
}
