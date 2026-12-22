package io.aigoodle.plugin.image;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.image.*;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.plugin.*;
import java.util.*;
import org.junit.jupiter.api.*;

class ImageGenerationPluginTest {
    ImageModelService models;
    ImageModel model;
    ImageGenerationPlugin plugin;
    PluginContext context;

    @BeforeEach
    void setup() throws Exception {
        models = mock(ImageModelService.class);
        model = mock(ImageModel.class);
        var endpoint = ModelEndpoint.builder().modelName("seedream").build();
        when(models.resolve(eq("tenant-a"), anyMap())).thenReturn(endpoint);
        when(models.create(endpoint)).thenReturn(model);
        when(model.generate(anyString(), anyList(), anyMap()))
                .thenReturn(Map.of(
                        "imageUrl",
                        "https://images.example/result.png",
                        "images",
                        List.of(Map.of("url", "https://images.example/result.png"))));
        plugin = new ImageGenerationPlugin(models);
        context = new PluginContext(
                new ConnectorExecutionContext("execution", "tenant-a", "user", null, null, "run", "image", Map.of()),
                Map.of(),
                Map.of(),
                (capability, inputs) -> null);
    }

    @Test
    void forwardsAndValidatesConfiguredGenerationTimeout() {
        plugin.execute(
                new PluginInvocation(
                        "generate",
                        Map.of("model", Map.of("modelId", "image-model"), "prompt", "cat", "timeoutSeconds", 600)),
                context);
        verify(model).generate("cat", List.of(), Map.of("timeoutSeconds", 600));
        for (Object invalid : List.of(0, -1, 601, 1.5, "300", Double.NaN)) {
            assertThatThrownBy(() -> plugin.execute(
                            new PluginInvocation(
                                    "generate",
                                    Map.of(
                                            "model",
                                            Map.of("modelId", "image-model"),
                                            "prompt",
                                            "cat",
                                            "timeoutSeconds",
                                            invalid)),
                            context))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("1–600");
        }
        assertThat(io.aigoodle.model.image.ImageModelTimeout.resolve(Map.of()).toSeconds())
                .isEqualTo(150);
    }

    @Test
    void textToImageUsesTenantModelAndIgnoresHiddenOldReferences() {
        var result = plugin.execute(
                new PluginInvocation(
                        "generate",
                        Map.of(
                                "model",
                                Map.of("modelId", "image-model"),
                                "prompt",
                                "A cat",
                                "referenceImages",
                                "/private/old-file",
                                "size",
                                "2K")),
                context);
        assertThat(result.result().success()).isTrue();
        verify(models).resolve("tenant-a", Map.of("modelId", "image-model"));
        verify(model).generate("A cat", List.of(), Map.of("size", "2K"));
        assertThat(plugin.manifest().actions().getFirst().idempotent()).isFalse();
        assertThat(plugin.manifest().actions().getFirst().metadata()).containsKey("workflowNode");
        var defaultFields =
                (Map<?, ?>) plugin.manifest().configurationUiSchema().get("fields");
        assertThat(((Map<?, ?>) defaultFields.get("defaultModel")).get("modelTypes"))
                .isEqualTo(List.of("IMAGE"));
        var actionUi =
                (Map<?, ?>) plugin.manifest().actions().getFirst().metadata().get("uiSchema");
        var actionFields = (Map<?, ?>) actionUi.get("fields");
        assertThat(((Map<?, ?>) actionFields.get("model")).get("modelTypes")).isEqualTo(List.of("IMAGE"));
    }

    private PluginContext withDefaultModel() {
        return new PluginContext(
                context.identity(),
                Map.of("defaultModel", Map.of("modelId", "plugin-model")),
                Map.of(),
                context.host());
    }

    @Test
    void usesPluginModelWhenNodeSelectionIsMissingOrCleared() {
        for (var inputs : List.of(
                Map.<String, Object>of("prompt", "cat"),
                Map.<String, Object>of("prompt", "cat", "model", Map.of()),
                Map.<String, Object>of("prompt", "cat", "model", Map.of("modelId", "", "modelName", "")))) {
            plugin.execute(new PluginInvocation("generate", inputs), withDefaultModel());
        }
        verify(models, times(3)).resolve("tenant-a", Map.of("modelId", "plugin-model"));
    }

    @Test
    void nodeModelOverridesPluginDefaultWithoutMergingSelections() {
        plugin.execute(
                new PluginInvocation("generate", Map.of("prompt", "cat", "model", Map.of("modelId", "node-model"))),
                withDefaultModel());
        verify(models).resolve("tenant-a", Map.of("modelId", "node-model"));
    }

    @Test
    void missingModelAtBothLevelsFailsBeforeGeneration() {
        assertThatThrownBy(() -> plugin.execute(new PluginInvocation("generate", Map.of("prompt", "cat")), context))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("默认图片模型");
        verifyNoInteractions(models);
    }

    @Test
    void imageToImageAcceptsUpstreamFilesAndDataUrls() {
        plugin.execute(
                new PluginInvocation(
                        "generate",
                        Map.of(
                                "model",
                                Map.of("modelId", "image-model"),
                                "prompt",
                                "Make it watercolor",
                                "mode",
                                "IMAGE_TO_IMAGE",
                                "referenceImages",
                                List.of(Map.of("url", "https://files.example/cat.png"), "data:image/png;base64,Y2F0"))),
                context);
        verify(model)
                .generate(
                        "Make it watercolor",
                        List.of("https://files.example/cat.png", "data:image/png;base64,Y2F0"),
                        Map.of());
    }

    @Test
    void rejectsInvalidReferencesBeforeModelCall() {
        for (Object references : List.of("/etc/passwd", Map.of("id", "file-1"))) {
            assertThatThrownBy(() -> plugin.execute(
                            new PluginInvocation(
                                    "generate",
                                    Map.of(
                                            "model",
                                            Map.of("modelId", "image-model"),
                                            "prompt",
                                            "cat",
                                            "mode",
                                            "IMAGE_TO_IMAGE",
                                            "referenceImages",
                                            references)),
                            context))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(models);
    }

    @Test
    void imageToImageWithoutReferencesFallsBackToTextToImage() {
        for (Object references : List.of(List.of(), "")) {
            plugin.execute(
                    new PluginInvocation(
                            "generate",
                            Map.of(
                                    "model",
                                    Map.of("modelId", "image-model"),
                                    "prompt",
                                    "cat",
                                    "mode",
                                    "IMAGE_TO_IMAGE",
                                    "referenceImages",
                                    references)),
                    context);
        }
        plugin.execute(
                new PluginInvocation(
                        "generate",
                        Map.of("model", Map.of("modelId", "image-model"), "prompt", "cat", "mode", "IMAGE_TO_IMAGE")),
                context);
        verify(model, times(3)).generate("cat", List.of(), Map.of());
    }

    @Test
    void rejectsInvalidModeOrPrompt() {
        assertThatThrownBy(() -> plugin.execute(new PluginInvocation("generate", Map.of("prompt", " ")), context))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plugin.execute(
                        new PluginInvocation("generate", Map.of("prompt", "cat", "mode", "unknown")), context))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(models);
    }

    @Test
    void managedReferenceIsAuthorizedAndResolvedOnlyAtModelBoundary() {
        var artifacts = mock(io.aigoodle.artifact.ArtifactService.class);
        plugin.setArtifacts(artifacts);
        String id = "a".repeat(64), path = "/agent-start/artifacts/" + id + "/content";
        when(artifacts.file("tenant-a", "user", id))
                .thenReturn(new io.aigoodle.artifact.ArtifactFile(
                        id, "image.png", "image", "image/png", 5, "READY", path, path, path + "?download=true"));
        when(artifacts.providerUrl("tenant-a", "user", id))
                .thenReturn("http://private-object-store/image?temporary=true");
        plugin.execute(
                new PluginInvocation(
                        "generate",
                        Map.of(
                                "model",
                                Map.of("modelId", "image-model"),
                                "prompt",
                                "edit",
                                "mode",
                                "IMAGE_TO_IMAGE",
                                "referenceImages",
                                List.of(Map.of("artifactId", id, "url", path)))),
                context);
        verify(artifacts).file("tenant-a", "user", id);
        verify(model).generate("edit", List.of("http://private-object-store/image?temporary=true"), Map.of());
    }

    @Test
    void inaccessibleArtifactReferenceCannotReachTheImageModel() {
        var artifacts = mock(io.aigoodle.artifact.ArtifactService.class);
        plugin.setArtifacts(artifacts);
        String id = "b".repeat(64);
        when(artifacts.file("tenant-a", "user", id)).thenThrow(new IllegalArgumentException("Artifact not found"));
        assertThatThrownBy(() -> plugin.execute(
                        new PluginInvocation(
                                "generate",
                                Map.of(
                                        "model",
                                        Map.of("modelId", "image-model"),
                                        "prompt",
                                        "edit",
                                        "mode",
                                        "IMAGE_TO_IMAGE",
                                        "referenceImages",
                                        "/agent-start/artifacts/" + id + "/content")),
                        context))
                .isInstanceOf(IllegalArgumentException.class);
        verify(model, never()).generate(anyString(), anyList(), anyMap());
    }
}
