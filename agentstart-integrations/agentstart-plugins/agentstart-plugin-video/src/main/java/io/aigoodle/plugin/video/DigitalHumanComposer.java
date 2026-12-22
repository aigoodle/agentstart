package io.aigoodle.plugin.video;

import io.aigoodle.artifact.Artifact;
import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.artifact.VideoCaptionService;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class DigitalHumanComposer {
    private static final Logger LOG = LoggerFactory.getLogger(DigitalHumanComposer.class);
    private static final Set<String> VIDEOS = Set.of("video/mp4", "video/webm", "video/quicktime");
    private static final Set<String> IMAGES = Set.of("image/jpeg", "image/png", "image/webp");
    static final long MAX_VIDEO_BYTES = 100L * 1024 * 1024;
    private final Semaphore jobs = new Semaphore(2);
    private final ArtifactService artifacts;

    public DigitalHumanComposer(ArtifactService artifacts) {
        this.artifacts = artifacts;
    }

    public enum Mode {
        SHOWCASE,
        OVERLAY,
        REPLACE,
        TRIM,
        CUT
    }

    public record Edit(Mode mode, String baseId, String insertId, Double start, Double end) {}

    static final class CompositionFailure extends RuntimeException {
        CompositionFailure(String message) {
            super(message);
        }
    }

    ArtifactFile compose(ConnectorExecutionContext identity, Edit edit) {
        String tenant = identity.tenantId();
        String owner = identity.userId();
        if (tenant == null || tenant.isBlank() || owner == null || owner.isBlank())
            throw new DigitalHumanComposer.CompositionFailure("请先登录后编辑视频。");
        if (edit == null || edit.mode() == null) throw new IllegalArgumentException("请选择视频编辑方式。");
        Mode mode = edit.mode();
        if (mode != Mode.SHOWCASE
                && (edit.start() == null
                        || edit.end() == null
                        || !Double.isFinite(edit.start())
                        || !Double.isFinite(edit.end())
                        || edit.start() < 0
                        || edit.end() - edit.start() < 0.099999))
            throw new IllegalArgumentException("请指定有效的起止时间，片段长度至少 0.1 秒。");
        Artifact base = input(tenant, owner, edit.baseId(), false);
        Artifact insert =
                switch (mode) {
                    case SHOWCASE, OVERLAY, REPLACE -> input(tenant, owner, edit.insertId(), mode != Mode.REPLACE);
                    default -> null;
                };
        return withWorkspace(dir -> {
            var renderer = new DigitalHumanFfmpeg(dir);
            Path main = download(tenant, owner, base, dir.resolve("base"));
            var original = renderer.inspect(main, base.mimeType());
            DigitalHumanFfmpeg.Media clip = null;
            if (insert != null) {
                Path extra = download(tenant, owner, insert, dir.resolve("insert"));
                clip = renderer.inspect(extra, insert.mimeType());
            }
            Path result = renderer.render(edit, original, clip);
            return artifacts.storeLocalFile(
                    tenant,
                    owner,
                    identity.attributes().get("conversationId") instanceof String id && !id.isBlank()
                            ? id
                            : base.conversationId(),
                    "media.compose",
                    "数字人视频 · "
                            + switch (mode) {
                                case SHOWCASE -> "商品展示";
                                case OVERLAY -> "画中画";
                                case REPLACE -> "片段替换";
                                case TRIM -> "截取片段";
                                case CUT -> "删除片段";
                            },
                    "digital-human.mp4",
                    "video/mp4",
                    result,
                    new ArtifactService.LocalOrigin(
                            identity.attributes().get("appId") instanceof String app ? app : identity.agentId(),
                            identity.executionId(),
                            identity.runId(),
                            identity.nodeId()));
        });
    }

    ArtifactFile caption(String tenant, String owner, String id, VideoCaptionService.Request request) {
        if (tenant == null || tenant.isBlank() || owner == null || owner.isBlank())
            throw new CompositionFailure("请先登录后编辑视频。");
        VideoCaptions.validate(request);
        var base = input(tenant, owner, id, false);
        return withWorkspace(dir -> {
            var renderer = new DigitalHumanFfmpeg(dir);
            var original = renderer.inspect(download(tenant, owner, base, dir.resolve("base")), base.mimeType());
            Files.writeString(dir.resolve("captions.ass"), VideoCaptions.ass(request, original));
            var result = renderer.caption(original);
            return artifacts.storeLocalFile(
                    tenant, owner, base.conversationId(), "media.compose", "数字人视频 · 带文字成片",
                    "digital-human-captioned.mp4", "video/mp4", result,
                    new ArtifactService.LocalOrigin(null, base.executionId(), base.runId(), "captions"));
        });
    }

    ArtifactFile composeTimeline(ConnectorExecutionContext identity, ShortDramaTimeline timeline) {
        String tenant = identity.tenantId(), owner = identity.userId();
        if (tenant == null || tenant.isBlank() || owner == null || owner.isBlank())
            throw new CompositionFailure("请先登录后合成视频。");
        return withWorkspace(dir -> {
            // Validate the entire sequence before downloading anything. Reused shots share one local source.
            var sources = new java.util.LinkedHashMap<String, Artifact>();
            for (var clip : timeline.clips()) {
                sources.computeIfAbsent(clip.artifactId(), id -> input(tenant, owner, id, true));
            }
            if (sources.values().stream().mapToLong(Artifact::byteSize).sum() > 300L * 1024 * 1024)
                throw new IllegalArgumentException("本集素材总大小不能超过 300 MB。");
            var ffmpeg = new DigitalHumanFfmpeg(dir);
            var media = new java.util.HashMap<String, DigitalHumanFfmpeg.Media>();
            for (var entry : sources.values()) {
                Path file = download(tenant, owner, entry, dir.resolve("source-" + media.size()));
                media.put(entry.id(), ffmpeg.inspect(file, entry.mimeType()));
            }
            var movie = timeline.render(dir, ffmpeg, media);
            return artifacts.storeLocalFile(
                    tenant,
                    owner,
                    identity.attributes().get("conversationId") instanceof String id ? id : null,
                    "media.compose",
                    timeline.title(),
                    timeline.title() + ".mp4",
                    "video/mp4",
                    movie,
                    new ArtifactService.LocalOrigin(
                            identity.attributes().get("appId") instanceof String app ? app : identity.agentId(),
                            identity.executionId(),
                            identity.runId(),
                            identity.nodeId()));
        });
    }

    private interface WorkspaceJob {
        ArtifactFile render(Path dir) throws IOException;
    }

    private ArtifactFile withWorkspace(WorkspaceJob job) {
        if (!jobs.tryAcquire()) throw new CompositionFailure("正在合成其他视频，请稍后重试。");
        Path dir = null;
        try {
            dir = Files.createTempDirectory("media-compose-");
            return job.render(dir);
        } catch (IOException | IllegalStateException e) {
            LOG.warn("Media composition failed: {}", e.getClass().getSimpleName());
            throw new DigitalHumanComposer.CompositionFailure("读写视频失败，请检查成果存储服务。");
        } finally {
            try {
                if (dir != null) clean(dir);
            } finally {
                jobs.release();
            }
        }
    }

    private Artifact input(String tenant, String owner, String id, boolean allowImage) {
        if (id == null || !id.matches("(?:[1-9][0-9]{0,18}|[a-f0-9]{64})"))
            throw new IllegalArgumentException("请选择已保存的素材。");
        Artifact artifact;
        try {
            artifact = artifacts.get(tenant, owner, id);
        } catch (IllegalArgumentException missing) {
            throw new IllegalArgumentException("素材不存在或无访问权限，请重新选择。");
        }
        boolean video = "video".equals(artifact.kind()) && VIDEOS.contains(artifact.mimeType());
        boolean image = "image".equals(artifact.kind()) && IMAGES.contains(artifact.mimeType());
        if (!"READY".equals(artifact.status()) || !video && !(allowImage && image))
            throw new IllegalArgumentException(
                    allowImage ? "请选择已保存的 JPG、PNG、WebP 图片或 MP4、MOV、WebM 视频。" : "请选择已保存的 MP4、MOV 或 WebM 视频。");
        if (artifact.byteSize() < 1 || artifact.byteSize() > (video ? MAX_VIDEO_BYTES : 20L * 1024 * 1024))
            throw new IllegalArgumentException("视频不能超过 100 MB，图片不能超过 20 MB。");
        return artifact;
    }

    private Path download(String tenant, String owner, Artifact file, Path destination) throws IOException {
        try (var input = artifacts.open(tenant, owner, file.id(), 0, file.byteSize());
                var output = Files.newOutputStream(destination)) {
            byte[] buffer = new byte[65536];
            long remaining = file.byteSize();
            while (remaining > 0) {
                int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) throw new IOException("Incomplete stored artifact");
                output.write(buffer, 0, read);
                remaining -= read;
            }
        }
        return destination;
    }

    private static void clean(Path dir) {
        try (var files = Files.list(dir)) {
            for (Path file : files.toList()) Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        } catch (IOException ignored) {
            LOG.warn("Cannot remove temporary video files");
        }
    }
}
