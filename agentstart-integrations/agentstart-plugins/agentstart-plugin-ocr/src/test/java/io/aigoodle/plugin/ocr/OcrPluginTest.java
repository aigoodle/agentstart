package io.aigoodle.plugin.ocr;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import io.aigoodle.artifact.Artifact;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.ConnectorException;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.connection.ConnectorConnectionService.ResolvedConnection;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.connector.execution.ConnectorExecutionRecorder;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.connector.execution.DefaultConnectorExecutionGateway;
import io.aigoodle.connector.persistence.ConnectorExecutionEntity;
import io.aigoodle.connector.persistence.ConnectorExecutionMapper;
import io.aigoodle.connector.registry.ConnectorRegistry;
import io.aigoodle.plugin.host.PluginHostFactory;
import io.aigoodle.plugin.runtime.PluginConnectorProvider;
import io.aigoodle.plugin.runtime.PluginWorkflowCatalog;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class OcrPluginTest {
    private static final String IMAGE =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jR9sAAAAASUVORK5CYII=";
    private static final Map<String, Object> RAW = Map.of("imageBase64", IMAGE, "mimeType", "image/png");
    private static final String SECRET = "private-token";
    private final ArtifactService artifacts = mock(ArtifactService.class);
    private final AtomicInteger calls = new AtomicInteger();
    private PluginConnectorProvider provider;
    private HttpServer server;
    private String endpoint;
    private volatile String authorization;
    private volatile String received;
    private volatile int status = 200;
    private volatile String reply =
            """
            {"text":"你好","blocks":[{"text":"你","confidence":0.95,"bbox":[1,2,3,4],"debug":"hidden"}],
             "secret":"private-token"}
            """;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/ocr";
        server.createContext("/ocr", exchange -> {
            calls.incrementAndGet();
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (status == 302) exchange.getResponseHeaders().set("Location", endpoint);
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        provider = new PluginConnectorProvider(
                List.of(new OcrPlugin(new OcrConfigurationPolicy(endpoint), artifacts)),
                request -> new ResolvedConnection(Map.of("endpoint", endpoint), Map.of("token", SECRET)),
                new PluginHostFactory(List.of(), Map.of()));
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private ConnectorExecutionRequest request(String surface, Map<String, Object> args) {
        return new ConnectorExecutionRequest(
                new ConnectorKey("plugin", "vision.ocr"),
                "recognize",
                null,
                null,
                args,
                new ConnectorExecutionContext(
                        "exec", "tenant", "owner", null, null, null, null, Map.of("surface", surface)));
    }

    @Test
    void internalImagesUseBearerAndReturnOnlyTypedTextAndBlocks() {
        var result = provider.execute(request("knowledge-ocr", RAW));
        assertThat(result.success()).isTrue();
        assertThat(authorization).isEqualTo("Bearer " + SECRET);
        assertThat(JsonUtils.parseMap(received)).isEqualTo(RAW);
        assertThat(result.data())
                .isEqualTo(Map.of(
                        "text",
                        "你好",
                        "blocks",
                        List.of(Map.of("text", "你", "confidence", 0.95, "bbox", List.of(1d, 2d, 3d, 4d)))));
        verifyNoInteractions(artifacts);
    }

    @Test
    void workflowAndActionCatalogsAcceptOnlyOwnedArtifacts() {
        var node = new PluginWorkflowCatalog(provider.manifests(), List.of())
                .list("tenant")
                .getFirst();
        assertThat(node.pluginId()).isEqualTo("vision.ocr");
        assertThat(node.id()).isEqualTo("recognize");
        assertThat(node.actions().getFirst().inputSchema())
                .contains("artifactId")
                .doesNotContain("imageBase64");
        for (String surface : List.of("workflow", "management-api")) {
            assertThatThrownBy(() -> provider.execute(request(surface, RAW))).isInstanceOf(ConnectorException.class);
            assertThatThrownBy(() -> provider.execute(request(
                            surface,
                            Map.of(
                                    "artifactId",
                                    "123",
                                    "endpoint",
                                    endpoint,
                                    "token",
                                    SECRET,
                                    "surface",
                                    "knowledge-ocr"))))
                    .isInstanceOf(ConnectorException.class)
                    .hasMessageNotContaining(SECRET);
        }
        assertThat(calls.get()).isZero();
        var bytes = Base64.getDecoder().decode(IMAGE);
        when(artifacts.get("tenant", "owner", "123"))
                .thenReturn(new Artifact(
                        "123",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "image",
                        "image/png",
                        bytes.length,
                        "READY",
                        0,
                        0,
                        null));
        when(artifacts.open("tenant", "owner", "123", 0, bytes.length))
                .thenAnswer(ignored -> new ByteArrayInputStream(bytes));
        reply = "{\"text\":\"ok\"}";
        for (String surface : List.of("workflow", "management-api")) {
            var result = provider.execute(request(surface, Map.of("artifactId", "123")));
            assertThat(result.data()).isEqualTo(Map.of("text", "ok", "blocks", List.of()));
        }
        assertThat(JsonUtils.parseMap(received)).isEqualTo(RAW);
        verify(artifacts, times(2)).open("tenant", "owner", "123", 0, bytes.length);
    }

    @Test
    void inaccessibleArtifactsAndMalformedOrOversizeImagesNeverLeaveTheHost() {
        when(artifacts.get("tenant", "owner", "124")).thenThrow(new IllegalArgumentException(SECRET));
        var bad = provider.execute(request("workflow", Map.of("artifactId", "124")));
        assertThat(bad.error().code()).isEqualTo("ocr_invalid_image");
        assertThat(bad.error().message()).doesNotContain(SECRET);
        assertThat(provider.execute(request("knowledge-ocr", Map.of("imageBase64", IMAGE, "mimeType", "image/jpeg")))
                        .success())
                .isFalse();
        var huge = Map.<String, Object>of("imageBase64", "A".repeat(13981017), "mimeType", "image/png");
        assertThatThrownBy(() -> provider.execute(request("knowledge-ocr", huge)))
                .isInstanceOf(ConnectorException.class);
        assertThat(calls.get()).isZero();
    }

    @Test
    void neverFollowsRedirectsOrEchoesUpstreamErrorsOrSecrets() {
        reply = JsonUtils.toJson(Map.of("text", SECRET, "debug", IMAGE));
        for (int code : List.of(302, 500, 200)) {
            status = code;
            var result = provider.execute(request("knowledge-ocr", RAW));
            assertThat(result.success()).isFalse();
            assertThat(result.toString()).doesNotContain(IMAGE, SECRET);
        }
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void gatewayAuditContainsOnlyTheResultStatusAndSanitizedErrors() {
        var mapper = mock(ConnectorExecutionMapper.class);
        var gateway = new DefaultConnectorExecutionGateway(
                new ConnectorRegistry(List.of(provider)), List.of(), new ConnectorExecutionRecorder(mapper));
        assertThat(gateway.execute(request("knowledge-ocr", RAW)).success()).isTrue();
        status = 500;
        reply = IMAGE + SECRET;
        assertThat(gateway.execute(request("knowledge-ocr", RAW)).success()).isFalse();
        assertThatThrownBy(() -> gateway.execute(request("management-api", RAW)))
                .isInstanceOf(ConnectorException.class);
        var records = ArgumentCaptor.forClass(ConnectorExecutionEntity.class);
        verify(mapper, times(3)).insert(records.capture());
        assertThat(records.getAllValues())
                .extracting(ConnectorExecutionEntity::getStatus)
                .containsExactly("SUCCESS", "FAILED", "FAILED");
        assertThat(records.getAllValues().toString()).doesNotContain("你好", IMAGE, SECRET);
    }

    @Test
    void endpointAndTokenCanOnlyComeFromStoredConfiguration() throws Exception {
        var policy = new OcrConfigurationPolicy(endpoint);
        assertThat(policy.resolve(Map.of("endpoint", endpoint), Map.of()).toString())
                .isEqualTo(endpoint);
        var cloud = Map.<String, Object>of("endpoint", "https://example.org/ocr");
        policy.validate(cloud, Map.of("token", SECRET));
        assertThatThrownBy(() -> policy.validate(cloud, Map.of())).isInstanceOf(IllegalArgumentException.class);
        for (String url : List.of(
                "https://127.0.0.1/ocr",
                "http://elsewhere/ocr",
                "https://user@host/ocr",
                "https://host/ocr?token=bad",
                "https://host/ocr#key",
                "file:///etc/hosts")) {
            assertThatThrownBy(() -> policy.resolve(Map.of("endpoint", url), Map.of("token", SECRET)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
