package io.aigoodle.artifact;

import static org.assertj.core.api.Assertions.*;

import io.minio.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Opt-in acceptance against real MinIO. Creates and removes only its own temporary bucket. */
@EnabledIfEnvironmentVariable(named = "ARTIFACT_TEST_MINIO_ENDPOINT", matches = ".+")
class MinioRoundTripTest {
    @Test
    void uploadsAndDownloadsExactBytesUsingExpiringUrl() throws Exception {
        String endpoint = System.getenv("ARTIFACT_TEST_MINIO_ENDPOINT"),
                access = System.getenv("ARTIFACT_TEST_MINIO_ACCESS_KEY"),
                secret = System.getenv("ARTIFACT_TEST_MINIO_SECRET_KEY");
        String bucket = "artifact-test-" + UUID.randomUUID();
        Path file = Files.createTempFile("artifact-test-", ".txt");
        Files.writeString(file, "成果库 MinIO 验收");
        try (var client = MinioClient.builder()
                        .endpoint(endpoint)
                        .credentials(access, secret)
                        .build();
                var objects = new MinioArtifactObjectStore(endpoint, access, secret, bucket)) {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            try {
                var stored = objects.put("roundtrip", "text/plain", file);
                assertThat(stored.size()).isEqualTo(Files.size(file));
                var url = objects.signedUrl(bucket, "roundtrip", "验收.txt", true);
                var response = HttpClient.newHttpClient()
                        .send(
                                HttpRequest.newBuilder(URI.create(url)).GET().build(),
                                HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.body()).isEqualTo(Files.readAllBytes(file));
                assertThat(url).contains("X-Amz-Expires=300");
                assertThat(response.headers().firstValue("content-disposition").orElse(""))
                        .contains("attachment");
            } finally {
                client.removeObject(RemoveObjectArgs.builder()
                        .bucket(bucket)
                        .object("roundtrip")
                        .build());
                client.removeBucket(RemoveBucketArgs.builder().bucket(bucket).build());
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
