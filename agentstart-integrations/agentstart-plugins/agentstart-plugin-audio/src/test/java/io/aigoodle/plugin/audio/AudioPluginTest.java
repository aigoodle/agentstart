package io.aigoodle.plugin.audio;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.artifact.Artifact;
import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.speech.SpeechModel;
import io.aigoodle.model.speech.SpeechModelService;
import io.aigoodle.plugin.PluginContext;
import io.aigoodle.plugin.PluginInvocation;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AudioPluginTest {
    private final SpeechModelService models = mock(SpeechModelService.class);
    private final ArtifactService files = mock(ArtifactService.class);
    private final Map<String, String> tts = Map.of("modelId", "tts");
    private final Map<String, String> stt = Map.of("modelId", "stt");
    private final PluginContext context = new PluginContext(
            new ConnectorExecutionContext(
                    "call", "tenant", "owner", "app", null, "run", "node", Map.of("conversationId", "chat")),
            Map.of("ttsModel", tts, "sttModel", stt),
            Map.of(),
            (name, args) -> null);
    private final ArtifactService.LocalOrigin origin = new ArtifactService.LocalOrigin("app", "call", "run", "node");

    @Test
    void nodeOverridesPluginAndClearingRestoresSynthesisDefault() throws IOException {
        var plugin = new AudioPlugin(models, files);
        var override = Map.of("modelId", "override");
        var request = new SpeechModel.Synthesis("朗读", "alloy", 1.2, "mp3", "慢读");
        var mp3 = "ID3-mock-fixture".getBytes(StandardCharsets.UTF_8);
        when(models.synthesize(eq("tenant"), anyMap(), eq(request))).thenReturn(mp3);
        var file =
                new ArtifactFile("123", "speech.mp3", "audio", "audio/mpeg", mp3.length, "READY", "/audio", null, null);
        when(files.storeBytes(
                        "tenant", "owner", "chat", "media.audio", "语音合成", "speech.mp3", "audio/mpeg", mp3, origin))
                .thenReturn(file);
        for (var selected : List.of(override, Map.of())) {
            plugin.execute(
                    new PluginInvocation(
                            "synthesize",
                            Map.of(
                                    "model",
                                    selected,
                                    "text",
                                    "朗读",
                                    "voice",
                                    "alloy",
                                    "speed",
                                    1.2,
                                    "format",
                                    "mp3",
                                    "instructions",
                                    "慢读")),
                    context);
        }
        verify(models).synthesize("tenant", override, request);
        verify(models).synthesize("tenant", tts, request);
    }

    @Test
    void transcribesOneOwnedArtifactAndExportsUtf8Markdown() throws IOException {
        var plugin = new AudioPlugin(models, files);
        byte[] input = "ID3-mock-fixture".getBytes(StandardCharsets.UTF_8);
        var audio = mock(Artifact.class);
        when(audio.kind()).thenReturn("audio");
        when(audio.status()).thenReturn("READY");
        when(audio.byteSize()).thenReturn((long) input.length);
        when(files.get("tenant", "owner", "123")).thenReturn(audio);
        when(files.open("tenant", "owner", "123", 0, input.length)).thenReturn(new ByteArrayInputStream(input));
        when(models.transcribe(eq("tenant"), eq(stt), any())).thenReturn("转写");
        when(files.storeBytes(
                        "tenant",
                        "owner",
                        "chat",
                        "media.audio",
                        "语音转写",
                        "transcript.md",
                        "text/markdown",
                        "转写".getBytes(StandardCharsets.UTF_8),
                        origin))
                .thenReturn(new ArtifactFile(
                        "456", "transcript.md", "document", "text/markdown", 6, "READY", "/file", null, null));
        var result = plugin.execute(
                new PluginInvocation(
                        "transcribe", Map.of("audio", List.of(Map.of("artifactId", "123")), "export", "md")),
                context);
        assertThat(result.result().data())
                .isEqualTo(Map.of(
                        "text",
                        "转写",
                        "files",
                        List.of(Map.of("artifactId", "456", "kind", "document", "url", "/file"))));
    }

    @Test
    void rejectsInvalidRequestsBeforeBillableWork() throws IOException {
        var plugin = new AudioPlugin(models, files);
        assertThatThrownBy(() ->
                        plugin.execute(new PluginInvocation("synthesize", Map.of("text", "测试", "speed", 3)), context))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plugin.execute(
                        new PluginInvocation("transcribe", Map.of("audio", List.of("123", "456"))), context))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AudioPlugin(models, null)
                        .execute(new PluginInvocation("synthesize", Map.of("text", "测试")), context))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(models, files);
    }
}
