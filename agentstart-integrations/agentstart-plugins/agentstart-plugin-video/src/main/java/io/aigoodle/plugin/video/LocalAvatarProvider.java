package io.aigoodle.plugin.video;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.*;
import io.aigoodle.model.video.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Separately installed, offline workers. Neither executable paths nor URLs come from a graph. */
final class LocalAvatarProvider implements ModelProvider {
    static final String VIDEO = "ditto-v0.4";
    static final String FLASH = "echomimic-v3-flash";
    static final String VOICE = "kokoro-v1.1-zh";
    static final String AUDIO = "data:audio/wav;base64,";
    static final Map<String, Integer> SPEAKERS = Map.of(
            "Cherry", 3, "Serena", 11, "Maia", 22, "Ethan", 58, "Kai", 67, "Neil", 75);
    private final Path root;

    static final class Installed implements Condition {
        static Path directory(org.springframework.core.env.Environment env) {
            String path = env.getProperty("spring-agent.plugins.video.local-directory");
            if (path != null && !path.isBlank()) return Path.of(path).toAbsolutePath().normalize();
            var server = Path.of("agentstart-server");
            return (Files.isDirectory(server) ? server : Path.of("."))
                    .resolve(".local/digital-human").toAbsolutePath().normalize();
        }

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var root = directory(context.getEnvironment());
            return Files.isRegularFile(root.resolve("avatar.py"))
                    && Files.isExecutable(root.resolve(".venv/bin/python"))
                    && Files.isRegularFile(root.resolve("kokoro-multi-lang-v1_1/model.onnx"))
                    && (Files.isRegularFile(root.resolve("checkpoints/ditto_pytorch/models/decoder.pth"))
                        || flashInstalled(root));
        }

        static boolean flashInstalled(Path root) {
            Path echo = root.resolve("echo");
            return Files.isRegularFile(echo.resolve(".ready"))
                    && Files.isExecutable(echo.resolve(".venv/bin/python"))
                    && Files.isRegularFile(echo.resolve("echomimic.py"))
                    && Files.isRegularFile(echo.resolve("repo/src/pipeline_wan_fun_inpaint_audio_2512.py"))
                    && Files.isRegularFile(echo.resolve("weights/flash/echomimicv3-flash-pro/diffusion_pytorch_model.safetensors"))
                    && Files.isRegularFile(echo.resolve("weights/audio/pytorch_model.bin"))
                    && Files.isRegularFile(echo.resolve("weights/wan/Wan2.1_VAE.pth"))
                    && Files.isRegularFile(echo.resolve("weights/wan/models_t5_umt5-xxl-enc-bf16.pth"))
                    && Files.isRegularFile(echo.resolve("weights/wan/models_clip_open-clip-xlm-roberta-large-vit-huge-14.pth"));
        }
    }

    LocalAvatarProvider(Path root) {
        this.root = root;
    }

    @Override public String getName() { return "local-avatar"; }
    @Override public String getLabel() { return "本机数字人"; }
    @Override public Set<ModelType> supportedModelTypes() { return Set.of(ModelType.TTS, ModelType.VIDEO); }
    @Override public CredentialSchema credentialSchema() { return CredentialSchema.of(); }
    @Override public List<PredefinedModel> predefinedModels() {
        var models = new ArrayList<PredefinedModel>();
        if (Installed.flashInstalled(root))
            models.add(PredefinedModel.builder().model(FLASH).label("EchoMimic V3 Flash").modelType(ModelType.VIDEO).build());
        if (Files.isRegularFile(root.resolve("checkpoints/ditto_pytorch/models/decoder.pth")))
            models.add(PredefinedModel.builder().model(VIDEO).modelType(ModelType.VIDEO).build());
        models.add(PredefinedModel.builder().model(VOICE).modelType(ModelType.TTS).build());
        return List.copyOf(models);
    }
    @Override public ChatModel createChatModel(ModelEndpoint endpoint) { throw new UnsupportedOperationException(); }
    @Override public EmbeddingModel createEmbeddingModel(ModelEndpoint endpoint) { throw new UnsupportedOperationException(); }

    @Override
    public VideoModel createVideoModel(ModelEndpoint endpoint) {
        String name = endpoint.getModelName();
        if (FLASH.equals(name) && Installed.flashInstalled(root)) return new LocalAvatarVideo(root, FLASH);
        if (VIDEO.equals(name) && Files.isRegularFile(root.resolve("checkpoints/ditto_pytorch/models/decoder.pth")))
            return new LocalAvatarVideo(root);
        throw new IllegalArgumentException("未安装该本地视频模型");
    }

    interface Speech extends VideoNarrator.InlineWav {}

    @Override
    public VideoNarrator createVideoNarrator(ModelEndpoint endpoint) {
        if (!VOICE.equals(endpoint.getModelName())) throw new IllegalArgumentException("未安装该本地语音模型");
        return new Speech() {
            @Override public Set<String> voices() { return SPEAKERS.keySet(); }
            @Override public String defaultVoice() { return "Cherry"; }

            @Override
            public Audio synthesize(String text, String voice, double rate) {
                if (!SPEAKERS.containsKey(voice)) throw new Failure(Problem.REJECTED);
                Path job = null;
                Process process = null;
                try {
                    job = Files.createTempDirectory(root, "speech-");
                    process = start(root, job, "speech", Map.of(
                            "text", text, "speaker", SPEAKERS.get(voice), "speed", rate));
                    if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0)
                        throw new Failure(Problem.REJECTED);
                    var wav = job.resolve("voice.wav");
                    if (Files.size(wav) > 2_000_000) throw new Failure(Problem.FORMAT);
                    var bytes = Files.readAllBytes(wav);
                    try (var sound = javax.sound.sampled.AudioSystem.getAudioInputStream(
                            new java.io.ByteArrayInputStream(bytes))) {
                        return new Audio(AUDIO + Base64.getEncoder().encodeToString(bytes),
                                sound.getFrameLength() / (double) sound.getFormat().getFrameRate());
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new Failure(Problem.CONNECTION);
                } catch (IOException | javax.sound.sampled.UnsupportedAudioFileException invalid) {
                    throw new Failure(Problem.FORMAT);
                } finally {
                    if (process != null && process.isAlive()) process.destroyForcibly();
                    if (job != null) clean(job);
                }
            }
        };
    }

    static Process start(Path root, Path job, String task, Map<String, Object> data) throws IOException {
        var builder = FLASH.equals(task)
                ? new ProcessBuilder(root.resolve("echo/.venv/bin/python").toString(), "echo/echomimic.py", job.toString())
                : new ProcessBuilder(root.resolve(".venv/bin/python").toString(), "avatar.py", task, job.toString());
        builder.directory(root.toFile()).redirectErrorStream(true)
                .redirectOutput(job.resolve("worker.log").toFile());
        builder.environment().keySet().retainAll(Set.of("PATH", "HOME", "LANG", "LD_LIBRARY_PATH", "CUDA_VISIBLE_DEVICES"));
        var process = builder.start();
        try (var input = process.getOutputStream()) {
            input.write(JsonUtils.toJson(data).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException failure) {
            process.destroyForcibly();
            throw failure;
        }
        return process;
    }

    static void clean(Path job) {
        try (var files = Files.list(job)) {
            for (Path file : files.toList()) Files.deleteIfExists(file);
            Files.deleteIfExists(job);
        } catch (IOException ignored) {
            // The worker may still be shutting down.
        }
    }
}
