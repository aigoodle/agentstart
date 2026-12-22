package io.aigoodle.plugin.video;

import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.video.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** The video worker atomically renames its output; the scheduled poller owns archival. */
final class LocalAvatarVideo implements VideoModel {
    private static final Map<String, Process> RUNNING = new ConcurrentHashMap<>();
    private static final Semaphore CAPACITY = new Semaphore(3);
    private final Path root;
    private final String model;
    private final Map<String, Object> speech = new HashMap<>();
    private record Origin(String app, String conversation, String execution, String run, String node) {}
    private Origin origin;

    LocalAvatarVideo(Path root) { this(root, LocalAvatarProvider.VIDEO); }

    LocalAvatarVideo(Path root, String model) {
        this.root = root;
        this.model = model;
    }

    @Override public List<String> operations() { return List.of("IMAGE_TO_VIDEO"); }
    @Override public DigitalHumanCapabilities digitalHuman() {
        return new DigitalHumanCapabilities(true, true, 3, 15);
    }

    @Override
    public Map<String, Object> parameterSchema() {
        return Map.of("type", "object", "required", List.of("img_url"), "additionalProperties", false,
                "properties", Map.of(
                        "img_url", Map.of("type", "string", "pattern", "^data:image/(png|jpeg|webp);base64,"),
                        "watermark", Map.of("type", "boolean"),
                        "duration", Map.of("type", "integer", "minimum", 3, "maximum", 15)));
    }

    void configure(ConnectorExecutionContext identity, Object nativeSpeech, String prompt) {
        origin = new Origin(Objects.toString(identity.attributes().get("appId"), identity.agentId()),
                Objects.toString(identity.attributes().get("conversationId"), null),
                identity.executionId(), identity.runId(), identity.nodeId());
        if (LocalAvatarProvider.FLASH.equals(model)) speech.put("prompt", prompt);
        // Pass the script separately. Stage directions and prompt text are never read aloud.
        if (nativeSpeech instanceof Map<?, ?> script) {
            speech.put("text", script.get("text"));
            speech.put("target", script.get("targetSeconds"));
            boolean male = prompt.contains("男声");
            speech.put("speaker", male ? 58 : prompt.contains("柔和有温度") ? 11 : 3);
            speech.put("speed", prompt.contains("开场有活力") ? 1.08 :
                    prompt.contains("关键词放慢") || prompt.contains("柔和有温度") ? 0.94 : 1.0);
        }
    }

    @Override
    public String submit(VideoRequest request) {
        var data = new HashMap<>(speech);
        var params = request.parameters();
        if (origin == null || !(params.get("img_url") instanceof String image)
                || !image.startsWith("data:image/") || !image.contains(";base64,"))
            throw new VideoSubmissionRejectedException("local_portrait_required");
        if (params.get("audio_url") instanceof String audio && audio.startsWith(LocalAvatarProvider.AUDIO))
            data.put("audio", audio.substring(LocalAvatarProvider.AUDIO.length()));
        if (!data.containsKey("audio") && !data.containsKey("text"))
            throw new VideoSubmissionRejectedException("local_speech_required");
        data.put("portrait", image.substring(image.indexOf(',') + 1));
        data.put("watermark", params.getOrDefault("watermark", true));
        if (!CAPACITY.tryAcquire()) throw new VideoSubmissionRejectedException("local_avatar_busy");
        String id = UUID.randomUUID().toString();
        Path job = directory(id);
        try {
            Files.createDirectory(job, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                    java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")));
            Files.writeString(job.resolve("origin.json"), JsonUtils.toJson(origin));
            Process process = LocalAvatarProvider.start(root, job,
                    LocalAvatarProvider.FLASH.equals(model) ? model : "video", data);
            RUNNING.put(id, process);
            process.onExit().orTimeout(15, TimeUnit.MINUTES).whenComplete((ignored, failure) -> {
                if (failure != null) process.destroyForcibly();
                RUNNING.remove(id, process);
                CAPACITY.release();
            });
            return id;
        } catch (IOException failure) {
            CAPACITY.release();
            LocalAvatarProvider.clean(job);
            throw new VideoSubmissionRejectedException("local_worker_unavailable");
        }
    }

    private Path directory(String id) {
        return root.resolve("video-" + UUID.fromString(id));
    }

    @Override
    public boolean cancel(String id) {
        var process = RUNNING.get(id);
        if (process == null) return false;
        try {
            Files.createFile(directory(id).resolve("cancelled"));
        } catch (IOException ignored) {
            return false;
        }
        process.destroyForcibly();
        return true;
    }

    @Override
    public VideoResult query(String id) {
        Path job = directory(id);
        var status = Files.exists(job.resolve("cancelled")) ? VideoResult.Status.CANCELLED
                : Files.isRegularFile(job.resolve("result.mp4")) ? VideoResult.Status.SUCCEEDED
                : RUNNING.containsKey(id) ? VideoResult.Status.RUNNING
                : VideoResult.Status.FAILED;
        return new VideoResult(status, null,
                status == VideoResult.Status.FAILED ? "local_avatar_render_failed" : null, Map.of());
    }

    VideoResult archive(VideoTaskStore.Task task, ArtifactService artifacts) {
        Path job = directory(task.vendorId());
        try {
            var saved = job.resolve("saved.id");
            if (!Files.exists(saved)) {
                var origin = JsonUtils.parse(Files.readString(job.resolve("origin.json")), Origin.class);
                var file = artifacts.storeLocalFile(task.tenant(), task.owner(), origin.conversation(),
                        "media.video", "本地数字人口播", "digital-human.mp4", "video/mp4", job.resolve("result.mp4"),
                        new ArtifactService.LocalOrigin(origin.app(), origin.execution(), origin.run(), origin.node()));
                Files.writeString(saved, file.artifactId());
            }
            String url = artifacts.url(task.tenant(), task.owner(), Files.readString(saved), false);
            return new VideoResult(VideoResult.Status.SUCCEEDED, url, null,
                    Map.of("model", model, "speech", LocalAvatarProvider.VOICE));
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    void cleanup(String id) {
        LocalAvatarProvider.clean(directory(id));
    }
}
