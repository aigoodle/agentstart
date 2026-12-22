package io.aigoodle.plugin.runtime;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.artifact.*;
import io.aigoodle.connector.*;
import io.aigoodle.connector.execution.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class PluginArtifactRecorderTest {
    @Test
    void recordsAllImageVideoAndEnterpriseFilesWithTrustedIdentity() {
        var service = mock(ArtifactService.class);
        var artifact = new Artifact(
                "id",
                "c",
                "e",
                "r",
                "n",
                "media.image",
                "title",
                "a.png",
                "image",
                "image/png",
                0,
                "PENDING",
                0,
                0,
                null);
        when(service.register(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        eq("app-id")))
                .thenReturn(artifact);
        var request = new ConnectorExecutionRequest(
                new ConnectorKey("plugin", "media.image"),
                "generate",
                null,
                null,
                Map.of(),
                new ConnectorExecutionContext(
                        "e", "tenant", "owner", null, null, "r", "n", Map.of("conversationId", "c", "appId", "app-id")));
        var ids = new PluginArtifactRecorder(service)
                .record(
                        request,
                        Map.of(
                                "images",
                                List.of(Map.of("url", "https://example.com/1"), Map.of("url", "https://example.com/2")),
                                "imageUrl",
                                "https://example.com/1",
                                "videoUrl",
                                "https://example.com/v",
                                "files",
                                List.of(Map.of(
                                        "url",
                                        "https://example.com/doc",
                                        "filename",
                                        "report.docx",
                                        "mimeType",
                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))));
        assertThat(ids).hasSize(4);
        verify(service, times(4))
                .register(
                        eq("tenant"),
                        eq("owner"),
                        eq("c"),
                        eq("e"),
                        eq("r"),
                        eq("n"),
                        eq("media.image"),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        eq("app-id"));
    }
}
