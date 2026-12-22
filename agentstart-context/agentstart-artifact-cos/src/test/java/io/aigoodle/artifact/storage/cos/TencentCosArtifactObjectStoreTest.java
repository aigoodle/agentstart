package io.aigoodle.artifact.storage.cos;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.model.*;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TencentCosArtifactObjectStoreTest {
    private TencentCosStorageProperties properties(String base) {
        return new TencentCosStorageProperties(
                "id", "secret", "ap-guangzhou", "images-1250000000", base, 10000, 180000, 128, 300, false);
    }

    @Test
    void publishesOnlyImageObjectsAndReturnsUnsignedPublicAddresses() throws Exception {
        var client = mock(COSClient.class, withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
        var p = new TencentCosStorageProperties(
                "id",
                "secret",
                "ap-guangzhou",
                "images-1250000000",
                "https://files.example",
                10000,
                180000,
                128,
                300,
                true,
                true);
        var path = Files.createTempFile("public-image", ".png");
        try (var store = new TencentCosArtifactObjectStore(p, client)) {
            Files.writeString(path, "image");
            store.put("artifacts/app/date/image.png", "image/png", path);
            store.put("artifacts/app/date/video.mp4", "video/mp4", path);
            var captor = ArgumentCaptor.forClass(PutObjectRequest.class);
            verify(client, times(2)).putObject(captor.capture());
            assertThat(captor.getAllValues().get(0).getCannedAcl()).isEqualTo(CannedAccessControlList.PublicRead);
            assertThat(captor.getAllValues().get(1).getCannedAcl()).isNull();
            assertThat(store.publicUrl(p.bucket(), "image.png", "image/png"))
                    .isEqualTo("https://files.example/image.png");
            assertThat(store.publicUrl(p.bucket(), "video.mp4", "video/mp4")).isNull();
            assertThat(store.publicUrl("other-bucket", "image.png", "image/png"))
                    .isNull();
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    void uploadsMimeAndBytesAndReturnsDurableEncodedUrl() throws Exception {
        var client = mock(COSClient.class, withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
        var file = Files.createTempFile("cos-test-", ".png");
        Files.writeString(file, "image bytes");
        try (var store = new TencentCosArtifactObjectStore(properties(""), client)) {
            var result = store.put("图片/a b.png", "image/png", file);
            assertThat(result.provider()).isEqualTo("cos");
            assertThat(result.size()).isEqualTo(Files.size(file));
            assertThat(result.url())
                    .isEqualTo("https://images-1250000000.cos.ap-guangzhou.myqcloud.com/%E5%9B%BE%E7%89%87/a%20b.png");
            var captor = ArgumentCaptor.forClass(PutObjectRequest.class);
            verify(client).putObject(captor.capture());
            var request = captor.getValue();
            assertThat(request.getBucketName()).isEqualTo(result.bucket());
            assertThat(request.getKey()).isEqualTo("图片/a b.png");
            assertThat(request.getFile()).isEqualTo(file.toFile());
            assertThat(request.getMetadata().getContentType()).isEqualTo("image/png");
            assertThat(request.getMetadata().getContentLength()).isEqualTo(Files.size(file));
        } finally {
            Files.deleteIfExists(file);
        }
        verify(client).shutdown();
    }

    @Test
    void supportsRangeStreamingAndExpiringDownloadUrls() throws Exception {
        var client = mock(COSClient.class, withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
        var object = new COSObject();
        object.setObjectContent(new COSObjectInputStream(
                new ByteArrayInputStream(new byte[] {2, 3, 4}),
                new org.apache.http.client.methods.HttpGet("https://objects.example/key")));
        when(client.getObject(any(GetObjectRequest.class))).thenReturn(object);
        when(client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
                .thenReturn(java.net
                        .URI
                        .create("https://signed.example/key?sign=temporary")
                        .toURL());
        try (var store = new TencentCosArtifactObjectStore(properties("https://cdn.example/images/"), client)) {
            assertThat(store.objectUrl("bucket", "a b.png")).isEqualTo("https://cdn.example/images/a%20b.png");
            try (var in = store.open("old-bucket", "key", 2, 3)) {
                assertThat(in.readAllBytes()).containsExactly(2, 3, 4);
            }
            var range = ArgumentCaptor.forClass(GetObjectRequest.class);
            verify(client).getObject(range.capture());
            assertThat(range.getValue().getBucketName()).isEqualTo("old-bucket");
            assertThat(range.getValue().getRange()).containsExactly(2, 4);
            long now = System.currentTimeMillis();
            assertThat(store.signedUrl("old-bucket", "key", "图像.png", true)).contains("sign=temporary");
            var signing = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
            verify(client).generatePresignedUrl(signing.capture());
            assertThat(signing.getValue().getExpiration()).isBetween(new Date(now + 299000), new Date(now + 301000));
            assertThat(signing.getValue().getResponseHeaders().getContentDisposition())
                    .contains("attachment", "filename*=UTF-8''%E5%9B%BE%E5%83%8F.png");
            assertThatThrownBy(() -> store.open("bucket", "key", -1, 5)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void signsCustomDomainForBrowserAndModelWithoutChangingTheUploadEndpoint() throws Exception {
        var client = mock(COSClient.class, withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
        var p = new TencentCosStorageProperties(
                "id",
                "secret",
                "ap-guangzhou",
                "images-1250000000",
                "https://as-cos.igoodidea.com",
                10000,
                180000,
                128,
                300,
                true);
        try (var store = new TencentCosArtifactObjectStore(p, client)) {
            for (String filename : java.util.List.of("图片.png", "movie.mp4")) {
                String signed = store.signedUrl(p.bucket(), "artifacts/ab/file", filename, false);
                var uri = java.net.URI.create(signed);
                assertThat(uri.getHost()).isEqualTo("as-cos.igoodidea.com");
                assertThat(uri.getPath()).isEqualTo("/artifacts/ab/file");
                assertThat(java.net.URLDecoder.decode(uri.getRawQuery(), java.nio.charset.StandardCharsets.UTF_8))
                        .contains("q-signature=", "q-header-list=host", "response-content-disposition=");
                assertThat(store.browserUrl(p.bucket(), "artifacts/ab/file", filename, true))
                        .startsWith("https://as-cos.igoodidea.com/")
                        .contains("attachment");
            }
            // Signing uses a separate client so uploads/range reads keep the standard COS service endpoint.
            verifyNoInteractions(client);
            when(client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
                    .thenReturn(java.net
                            .URI
                            .create("https://old-bucket.cos.ap-guangzhou.myqcloud.com/key?sign=old")
                            .toURL());
            assertThat(store.browserUrl("old-bucket", "key", "file.png", false))
                    .startsWith("https://old-bucket.cos.ap-guangzhou.myqcloud.com/");
            assertThat(store.signedUrl("old-bucket", "key", "file.png", false))
                    .startsWith("https://old-bucket.cos.ap-guangzhou.myqcloud.com/");
        }
        verify(client).shutdown();
    }

    @Test
    void explicitProxyModeRemainsSupportedAndCustomSigningRequiresAnOriginWithoutAPrefix() {
        try (var store = new TencentCosArtifactObjectStore(properties("https://cdn.example/images/"))) {
            assertThat(store.browserUrl("bucket", "key", "file.png", false)).isNull();
        }
        var invalid = new TencentCosStorageProperties(
                "id", "secret", "ap-guangzhou", "bucket", "https://cdn.example/images/", 10000, 180000, 128, 300, true);
        assertThatThrownBy(() -> new TencentCosArtifactObjectStore(invalid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("without a path prefix");
    }

    @Test
    void defaultsToDirectCosAccessWithoutRequiringACustomDomain() {
        var environment = new org.springframework.mock.env.MockEnvironment();
        var defaults = org.springframework.boot.context.properties.bind.Binder.get(environment)
                .bindOrCreate("spring-agent.artifacts.cos", TencentCosStorageProperties.class);
        assertThat(defaults.directAccess()).isTrue();
        var client = mock(COSClient.class, withSettings().mockMaker(org.mockito.MockMakers.SUBCLASS));
        var p = new TencentCosStorageProperties(
                "id", "secret", "ap-guangzhou", "images-1250000000", "", 10000, 180000, 128, 300, true);
        try (var store = new TencentCosArtifactObjectStore(p, client)) {
            when(client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
                    .thenReturn(java.net
                            .URI
                            .create("https://images-1250000000.cos.ap-guangzhou.myqcloud.com/file.png?q-signature=test")
                            .toURL());
            assertThat(store.browserUrl(p.bucket(), "file.png", "file.png", false))
                    .startsWith("https://images-1250000000.cos.ap-guangzhou.myqcloud.com/");
        } catch (java.net.MalformedURLException error) {
            throw new AssertionError(error);
        }
    }

    @Test
    void missingCredentialsAndUnsafeBaseUrlAreRejected() {
        var empty =
                new TencentCosStorageProperties("", "", "ap-guangzhou", "bucket", "", 10000, 180000, 128, 300, false);
        try (var store = new TencentCosArtifactObjectStore(empty)) {
            assertThatThrownBy(() -> store.signedUrl("bucket", "key", "a.png", false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("required");
        }
        try (var store = new TencentCosArtifactObjectStore(properties("https://user:password@cdn.example"))) {
            assertThatThrownBy(() -> store.objectUrl("bucket", "key")).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
