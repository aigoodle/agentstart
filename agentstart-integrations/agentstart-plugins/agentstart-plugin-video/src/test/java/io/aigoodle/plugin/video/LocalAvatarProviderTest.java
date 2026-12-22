package io.aigoodle.plugin.video;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.video.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

class LocalAvatarProviderTest {
    @TempDir Path root;

    @Test
    @EnabledIfSystemProperty(named = "avatar.home", matches = ".+")
    void installedWorkersRenderAndArchiveOnce() throws Exception {
        Path home = Path.of(System.getProperty("avatar.home")).toAbsolutePath();
        var local = new LocalAvatarProvider(home);
        var narrator = local.createVideoNarrator(ModelEndpoint.builder().modelName(LocalAvatarProvider.VOICE).build());
        var audio = narrator.synthesize("大家好，欢迎体验本地数字人口播。让我们一起探索新的可能。", "Cherry", 1);
        assertTrue(audio.seconds() >= 3 && audio.seconds() <= 15);
        var model = ModelEndpoint.builder().modelName(System.getProperty("avatar.model", LocalAvatarProvider.VIDEO)).build();
        var video = (LocalAvatarVideo) local.createVideoModel(model);
        video.configure(new ConnectorExecutionContext("execution", "tenant", "user", "app", "workflow", "run",
                "render", Map.of("conversationId", "chat")), null, "本机口播");
        var image = Files.readAllBytes(Path.of(System.getProperty("avatar.portrait")));
        String id = video.submit(new VideoRequest("本机口播", Map.of(
                "img_url", "data:image/png;base64," + Base64.getEncoder().encodeToString(image),
                "audio_url", audio.url())));
        try {
            var poller = (LocalAvatarVideo) local.createVideoModel(model);
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofMinutes(3))
                    .until(() -> poller.query(id).terminal());
            assertEquals(VideoResult.Status.SUCCEEDED, poller.query(id).status(),
                    () -> {
                        try { return Files.readString(home.resolve("video-" + id).resolve("worker.log")); }
                        catch (java.io.IOException ignored) { return "No worker log"; }
                    });
            var artifacts = mock(ArtifactService.class);
            var task = new VideoTaskStore.Task("task", "tenant", "user", "", "", id, "RUNNING",
                    null, null, false, 1, null, null);
            var file = home.resolve("video-" + id).resolve("result.mp4");
            assertTrue(Files.size(file) > 10_000);
            var origin = new ArtifactService.LocalOrigin("app", "execution", "run", "render");
            when(artifacts.storeLocalFile("tenant", "user", "chat", "media.video", "本地数字人口播",
                    "digital-human.mp4", "video/mp4", file, origin)).thenReturn(
                    new ArtifactFile("output", "digital-human.mp4", "video", "video/mp4",
                            Files.size(file), "READY", "", "", ""));
            when(artifacts.url("tenant", "user", "output", false)).thenReturn("local-test");
            assertEquals("local-test", poller.archive(task, artifacts).videoUrl());
            assertEquals("local-test", poller.archive(task, artifacts).videoUrl());
            verify(artifacts, times(1)).storeLocalFile("tenant", "user", "chat", "media.video",
                    "本地数字人口播", "digital-human.mp4", "video/mp4", file, origin);
        } finally {
            video.cleanup(id);
        }
    }

    @Test void advertisesOnlyInstalledModelNames() throws Exception {
        Files.createDirectories(root.resolve("checkpoints/ditto_pytorch/models"));
        Files.createFile(root.resolve("checkpoints/ditto_pytorch/models/decoder.pth"));
        var local = new LocalAvatarProvider(root);
        assertThrows(IllegalArgumentException.class, () -> local.createVideoModel(
                ModelEndpoint.builder().modelName("wan2.6-i2v").build()));
        var speaker = local.createVideoNarrator(ModelEndpoint.builder().modelName("kokoro-v1.1-zh").build());
        assertTrue(speaker.voices().contains(speaker.defaultVoice()));
        assertThrows(VideoNarrator.Failure.class, () -> speaker.synthesize("你好", "unknown", 1));
        var caps = local.createVideoModel(ModelEndpoint.builder().modelName("ditto-v0.4").build()).digitalHuman();
        assertTrue(caps.nativeSpeech() && caps.fixedVoice());
        assertEquals(15, caps.maxSeconds());
    }

    @Test void flashRequiresVerifiedWeightsAndKeepsBothSpeechModes() throws Exception {
        var local = new LocalAvatarProvider(root);
        var endpoint = ModelEndpoint.builder().modelName(LocalAvatarProvider.FLASH).build();
        assertThrows(IllegalArgumentException.class, () -> local.createVideoModel(endpoint));
        for (String file : List.of(".venv/bin/python", "echomimic.py", "repo/src/pipeline_wan_fun_inpaint_audio_2512.py",
                "weights/flash/echomimicv3-flash-pro/diffusion_pytorch_model.safetensors",
                "weights/audio/pytorch_model.bin", "weights/wan/Wan2.1_VAE.pth",
                "weights/wan/models_t5_umt5-xxl-enc-bf16.pth",
                "weights/wan/models_clip_open-clip-xlm-roberta-large-vit-huge-14.pth")) {
            var path = root.resolve("echo").resolve(file);
            Files.createDirectories(path.getParent());
            Files.createFile(path);
        }
        assertTrue(root.resolve("echo/.venv/bin/python").toFile().setExecutable(true));
        assertThrows(IllegalArgumentException.class, () -> local.createVideoModel(endpoint));
        Files.createFile(root.resolve("echo/.ready"));
        var capabilities = local.createVideoModel(endpoint).digitalHuman();
        assertTrue(capabilities.nativeSpeech() && capabilities.fixedVoice());
        assertEquals(15, capabilities.maxSeconds());
        assertTrue(local.predefinedModels().stream().anyMatch(model -> model.getModel().equals(LocalAvatarProvider.FLASH)));
    }

    @Test void rejectsRemoteAssetsAndInvalidJobPaths() {
        var video = new LocalAvatarVideo(root);
        video.configure(io.aigoodle.connector.execution.ConnectorExecutionContext.anonymous(),
                Map.of("text", "测试口播"), "演示");
        assertThrows(VideoSubmissionRejectedException.class, () -> video.submit(
                new VideoRequest("演示", Map.of("img_url", "https://example.org/image.png"))));
        assertThrows(IllegalArgumentException.class, () -> video.query("../outside"));
    }

    @Test void onlyAtomicOutputIsReadyAfterRestart() throws Exception {
        var video = new LocalAvatarVideo(root);
        String id = UUID.randomUUID().toString();
        var job = Files.createDirectory(root.resolve("video-" + id));
        Files.createFile(job.resolve("ready.mp4"));
        assertEquals(VideoResult.Status.FAILED, video.query(id).status());
        Files.move(job.resolve("ready.mp4"), job.resolve("result.mp4"));
        assertEquals(VideoResult.Status.SUCCEEDED, video.query(id).status());
        video.cleanup(id);
        assertFalse(Files.exists(job));
    }
}
