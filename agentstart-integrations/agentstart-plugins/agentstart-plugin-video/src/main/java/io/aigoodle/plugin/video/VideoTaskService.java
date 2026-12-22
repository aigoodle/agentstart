package io.aigoodle.plugin.video;

import com.networknt.schema.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.service.CredentialCodec;
import io.aigoodle.model.video.*;
import io.aigoodle.plugin.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;

/** Generic video lifecycle. No vendor API details or credentials cross the plugin boundary. */
public final class VideoTaskService implements AutoCloseable {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(VideoTaskService.class);
    private final java.util.concurrent.ThreadPoolExecutor polling = new java.util.concurrent.ThreadPoolExecutor(
            4,
            4,
            0,
            java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.SynchronousQueue<>(),
            Thread.ofPlatform().daemon(true).name("video-poll-", 0).factory());
    private final VideoTaskStore store;
    private final VideoModelService models;
    private final CredentialCodec codec;
    private io.aigoodle.artifact.ArtifactService artifacts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setArtifacts(io.aigoodle.artifact.ArtifactService artifacts) {
        this.artifacts = artifacts;
    }

    public VideoTaskService(VideoTaskStore store, VideoModelService models, CredentialCodec codec) {
        this.store = store;
        this.models = models;
        this.codec = codec;
    }

    public PluginResult submit(PluginInvocation invocation, PluginContext context) {
        String tenant = context.identity().tenantId(), key = key(context);
        String hash = digest(canonical(invocation.inputs()));
        var previous = store.byInvocation(tenant, key);
        if (previous != null) {
            if (!Objects.equals(previous.owner(), context.identity().userId()))
                throw new IllegalArgumentException("Video task does not belong to this user");
            if (!previous.requestHash().equals(hash))
                throw new IllegalArgumentException("Execution ID reused with different video inputs");
            return result(previous);
        }
        var options = new LinkedHashMap<>(map(invocation.inputs().get("parameters")));
        boolean smart = options.containsKey("nativeSpeech");
        boolean speaking = smart || options.containsKey("narration");
        Object selected = invocation.inputs().get("model");
        if (speaking && options.containsKey("videoModelId")) {
            if (!(options.remove("videoModelId") instanceof String id))
                throw new IllegalArgumentException("请选择已启用的视频模型");
            if (!id.isBlank()) selected = Map.of("modelId", id);
        }
        if (emptyModel(selected)) selected = context.configuration().get("defaultModel");
        if (emptyModel(selected)) throw new IllegalArgumentException("请选择视频模型，或在插件管理中设置默认视频模型");
        var selection = map(selected);
        var endpoint = models.resolve(tenant, selection);
        var video = models.create(endpoint);
        var parameters = new LinkedHashMap<String, Object>();
        var schema = video.parameterSchema();
        var allowed = map(schema.get("properties"));
        if (endpoint.getProperties() != null)
            endpoint.getProperties().forEach((name, value) -> {
                if (allowed.containsKey(name)) parameters.put(name, value);
            });
        parameters.putAll(options);
        if (parameters.containsKey("audio_url"))
            throw new IllegalArgumentException("配音地址仅可由服务端生成");
        if (!(invocation.inputs().get("prompt") instanceof String prompt) || prompt.isBlank())
            throw new IllegalArgumentException("Video prompt is required");
        VideoNarration narration = null;
        var limits = video.digitalHuman();
        if (video instanceof LocalAvatarVideo local) {
            if (!speaking) throw new IllegalArgumentException("本地数字人需要人物首帧和口播文案");
            local.configure(context.identity(), parameters.get("nativeSpeech"), prompt);
        }
        if (speaking) {
            limits.requireMode(smart, endpoint.getModelName());
            video.configureDigitalHuman(parameters, smart);
        }
        if (smart) {
            prompt += VideoNarration.prepareNative(
                    limits, parameters, tenant, context.identity().userId(), artifacts);
        } else if (parameters.containsKey("narration")) {
            narration = VideoNarration.prepare(
                    parameters, tenant, context.identity().userId(), models, artifacts);
            if ((video instanceof LocalAvatarVideo) != (narration.narrator() instanceof VideoNarrator.InlineWav))
                throw new IllegalArgumentException("本地数字人视频与本地配音模型必须配套使用");
        } else if (video instanceof GatewayVideoModel) {
            if (artifacts == null) throw new IllegalArgumentException("本地视频生成需要配置成果库");
            if (parameters.containsKey("img_url"))
                VideoNarration.prepareFirstFrame(parameters, tenant, context.identity().userId(), artifacts);
        } else if (artifacts != null) {
            var resolved = artifacts.resolveProviderReferences(
                    tenant, context.identity().userId(), parameters);
            parameters.clear();
            parameters.putAll(map(resolved));
        }
        var validator = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(JsonUtils.mapper().valueToTree(schema).toString(), InputFormat.JSON);
        if (!validator
                .validate(JsonUtils.mapper().valueToTree(parameters).toString(), InputFormat.JSON)
                .isEmpty())
            throw new IllegalArgumentException(speaking
                    ? "所选模型不支持当前口播参数，请在流程中检查首帧、分辨率和时长设置"
                    : "Video parameters are not supported by the selected model");
        if (prompt.length() > video.maxPromptLength())
            throw new IllegalArgumentException(
                    "Video prompt exceeds selected model's character limit: " + video.maxPromptLength());
        String id = com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
        Map<String, Object> savedConfig = new LinkedHashMap<>();
        var trace = VideoTaskTrace.capture(context.identity(), endpoint, prompt, parameters.containsKey("img_url"), speaking);
        savedConfig.put("trace", trace);
        savedConfig.put("endpoint", JsonUtils.mapper().convertValue(endpoint, Map.class));
        if (video instanceof GatewayVideoModel) {
            var identity = context.identity();
            savedConfig.put("origin", new io.aigoodle.artifact.ArtifactService.LocalOrigin(
                    Objects.toString(identity.attributes().get("appId"), identity.agentId()),
                    identity.executionId(), identity.runId(), identity.nodeId()));
            savedConfig.put("conversation", Objects.toString(identity.attributes().get("conversationId"), ""));
        }
        String encrypted = codec.encode(tenant, savedConfig);
        if (!store.reserve(id, key, tenant, context.identity().userId(), hash, encrypted)) {
            var raced = store.byInvocation(tenant, key);
            if (raced == null
                    || !raced.requestHash().equals(hash)
                    || !Objects.equals(raced.owner(), context.identity().userId()))
                throw new IllegalArgumentException("Video invocation conflict");
            return result(raced);
        }
        LOG.info("Video reserved taskId={} {}", id, trace);
        if (video instanceof GatewayVideoModel && trace.promptUrlWithoutFrame())
            LOG.warn("Video input taskId={} code=prompt_url_without_frame 提示词中的链接不会被读取为首帧 {}", id, trace);
        if (narration != null) {
            // Both paid calls share a committed reservation. Never retry synthesis on replay,
            // including when the speech service times out or returns out-of-range audio.
            VideoNarrator.Audio audio;
            try {
                audio = narration.synthesize();
            } catch (RuntimeException failure) {
                LOG.warn("Video failed taskId={} stage=narration cause={} {}", id, VideoTaskTrace.cause(failure), trace);
                store.rejected(tenant, id, failure instanceof VideoNarrator.Failure known
                        ? known.problem().code() : "narration_failed");
                return result(store.get(tenant, id));
            }
            if (audio.seconds() < limits.minSeconds() || audio.seconds() > limits.maxSeconds()) {
                store.rejected(tenant, id, audio.seconds() < limits.minSeconds() ? "narration_too_short" : "narration_too_long");
                return result(store.get(tenant, id));
            }
            parameters.put("duration", (int) Math.ceil(audio.seconds()));
            parameters.put("audio_url", audio.url());
        }
        String vendorId = null;
        try {
            var request = new VideoRequest(prompt, parameters);
            vendorId = video instanceof GatewayVideoModel gateway ? gateway.submit(request, id) : video.submit(request);
            store.accepted(tenant, id, vendorId);
            LOG.info("Video accepted taskId={} vendorTaskId={} {}", id, VideoTaskTrace.safe(vendorId), trace);
        } catch (VideoSubmissionRejectedException rejected) {
            LOG.warn("Video rejected taskId={} stage=submit cause={} {}", id, VideoTaskTrace.cause(rejected), trace);
            store.rejected(tenant, id, rejected.getCode());
            return result(store.get(tenant, id));
        } catch (RuntimeException failure) {
            LOG.error("Video uncertain taskId={} vendorTaskId={} stage=submit cause={} {}",
                    id, VideoTaskTrace.safe(vendorId), VideoTaskTrace.cause(failure), trace);
            store.unknown(tenant, id);
            return result(store.get(tenant, id));
        }
        return result(store.get(tenant, id));
    }

    public PluginResult query(PluginTask task, PluginContext context) {
        var saved = owned(task, context);
        return result(saved);
    }

    public PluginResult cancel(PluginTask task, PluginContext context) {
        var saved = owned(task, context);
        store.requestCancel(saved.tenant(), saved.id());
        var current = store.get(saved.tenant(), saved.id());
        if (Set.of("QUEUED", "RUNNING", "UNKNOWN", "SUBMITTING").contains(current.status()))
            return PluginResult.failure(
                    "video_cancellation_pending", "Cancellation request persisted; vendor task has not stopped", false);
        return PluginResult.success(Map.of("status", current.status()));
    }

    public void recover() {
        for (var task : store.due(20)) {
            try {
                polling.execute(() -> poll(task));
            } catch (java.util.concurrent.RejectedExecutionException busy) {
                break;
            }
        }
    }

    @Override
    public void close() {
        polling.shutdownNow();
    }

    private void poll(VideoTaskStore.Task saved) {
        if (!Set.of("QUEUED", "RUNNING").contains(saved.status())) return;
        String token = store.claim(saved);
        if (token == null) return;
        // Reload after claim so a concurrent cancellation request is not lost.
        var task = store.get(saved.tenant(), saved.id());
        String stage = "restore";
        VideoTaskTrace trace = null;
        try (var scope = new VideoTaskTrace.Scope()) {
            var config = codec.decode(task.tenant(), task.endpointCipher());
            if (config.containsKey("trace")) {
                trace = JsonUtils.convert(config.get("trace"), VideoTaskTrace.class);
                scope.bind(trace);
            }
            var endpoint = JsonUtils.convert(config.get("endpoint"), ModelEndpoint.class);
            var video = models.create(endpoint);
            boolean expired = Instant.now().isAfter(task.deadline());
            stage = "cancel";
            if (task.cancel() || expired) video.cancel(task.vendorId());
            stage = "query";
            var output = video.query(task.vendorId());
            stage = "archive";
            if (video instanceof LocalAvatarVideo local && output.status() == VideoResult.Status.SUCCEEDED)
                output = local.archive(task, artifacts);
            if (video instanceof GatewayVideoModel local && output.status() == VideoResult.Status.SUCCEEDED
                    && config.containsKey("origin"))
                output = archiveGateway(local, task, config, output);
            String status = expired && !output.terminal() ? "EXPIRED" : output.status().name();
            stage = "persist";
            store.finish(
                    task,
                    token,
                    status,
                    JsonUtils.toJson(output),
                    output.errorCode(),
                    5);
            if (!status.equals(task.status())) {
                var logger = "FAILED".equals(status) || "EXPIRED".equals(status) ? LOG.atError() : LOG.atInfo();
                logger.log("Video status={} taskId={} vendorTaskId={} attempt={} code={} diagnostic={} {}",
                        status, task.id(), VideoTaskTrace.safe(task.vendorId()), task.attempts() + 1,
                        VideoTaskTrace.safe(output.errorCode()), output.diagnostic(), trace);
            }
            stage = "cleanup";
            if (video instanceof LocalAvatarVideo local && output.terminal()) local.cleanup(task.vendorId());
        } catch (RuntimeException failure) {
            LOG.warn("Video poll error taskId={} vendorTaskId={} stage={} attempt={} cause={} {}", task.id(),
                    VideoTaskTrace.safe(task.vendorId()), stage, task.attempts() + 1, VideoTaskTrace.cause(failure), trace);
            if ("cleanup".equals(stage)) return;
            store.finish(
                    task,
                    token,
                    Instant.now().isAfter(task.deadline()) ? "EXPIRED" : task.status(),
                    task.result(),
                    "video_poll_failed",
                    Math.min(60, 5 + task.attempts() * 5));
        }
    }

    private VideoResult archiveGateway(GatewayVideoModel model, VideoTaskStore.Task task,
            Map<String, Object> config, VideoResult result) {
        var origin = JsonUtils.convert(config.get("origin"), io.aigoodle.artifact.ArtifactService.LocalOrigin.class);
        try {
            var path = java.nio.file.Files.createTempFile("agentstart-video-", ".mp4");
            try {
                model.download(task.vendorId(), path);
                var file = artifacts.storeLocalFile(task.tenant(), task.owner(),
                        Objects.toString(config.get("conversation"), null), "media.video", "本地生成视频",
                        "video.mp4", "video/mp4", path, origin);
                return new VideoResult(result.status(), file.url(), null, result.usage());
            } finally {
                java.nio.file.Files.deleteIfExists(path);
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private VideoTaskStore.Task owned(PluginTask task, PluginContext context) {
        var saved = store.byInvocation(context.identity().tenantId(), key(context));
        if (saved == null
                || !saved.id().equals(task.id())
                || !Objects.equals(saved.owner(), context.identity().userId()))
            throw new IllegalArgumentException("Video task does not belong to this execution");
        return saved;
    }

    private PluginResult result(VideoTaskStore.Task task) {
        if (Set.of("SUBMITTING", "QUEUED", "RUNNING").contains(task.status()))
            return PluginResult.pending(new PluginTask(
                    task.id(),
                    Map.of(
                            "status",
                            task.status(),
                            "poll_attempts",
                            task.attempts(),
                            "updated_at",
                            task.updatedAt() == null ? "" : task.updatedAt().toString(),
                            "message",
                            switch (task.status()) {
                                case "SUBMITTING" -> "正在提交视频任务";
                                case "QUEUED" -> "视频任务排队中";
                                default -> "视频生成中";
                            }),
                    Instant.now().plusSeconds(2)));
        if ("SUCCEEDED".equals(task.status())) {
            var output = JsonUtils.parse(task.result(), VideoResult.class);
            return PluginResult.success(Map.of(
                    "taskId",
                    task.id(),
                    "status",
                    "SUCCEEDED",
                    "videoUrl",
                    output.videoUrl(),
                    "usage",
                    output.usage()));
        }
        if ("FAILED".equals(task.status()) && task.error() != null) {
            String gatewayMessage = GatewayVideoModel.failureMessage(task.error());
            if (gatewayMessage != null) {
                var diagnostic = task.result() == null ? null : JsonUtils.parse(task.result(), VideoResult.class).diagnostic();
                return PluginResult.failure(task.error(), gatewayMessage
                        + "（任务 " + task.id() + "，" + task.error()
                        + (diagnostic == null ? "" : "，阶段 " + diagnostic.stage()) + "）", false);
            }
            for (var reason : VideoNarrator.Problem.values()) {
                if (reason.code().equals(task.error())) return PluginResult.failure(task.error(), reason.message(), false);
            }
            String message =
                    switch (task.error()) {
                        case "narration_failed" -> "配音合成或音频校验失败，未提交视频任务。请检查语音模型和网络配置。";
                        case "narration_too_short" -> "配音短于所选模型的最小时长，未提交视频任务。请增加文案。";
                        case "narration_too_long" -> "配音超过所选模型的最长时长，未提交视频任务。请精简文案或分段生成。";
                        default -> null;
                    };
            if (message != null) return PluginResult.failure(task.error(), message, false);
        }
        return PluginResult.failure(
                "video_" + task.status().toLowerCase(Locale.ROOT),
                "Video task " + task.status() + " (" + task.id() + ")"
                        + (task.error() == null ? "" : "; " + task.error())
                        + ("UNKNOWN".equals(task.status()) ? "; reconcile vendor submission before retrying" : ""),
                false);
    }

    private static boolean emptyModel(Object value) {
        if (value == null) return true;
        if (!(value instanceof Map<?, ?> selection)) return false;
        return List.of("modelId", "providerName", "modelName").stream()
                .allMatch(key -> selection.get(key) == null
                        || String.valueOf(selection.get(key)).isBlank());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        if (value == null) return Map.of();
        if (!(value instanceof Map<?, ?>)) throw new IllegalArgumentException("Video configuration must be an object");
        return (Map<String, Object>) value;
    }

    private static String key(PluginContext context) {
        String tenant = context.identity().tenantId(),
                execution = context.identity().executionId();
        if (tenant == null || tenant.isBlank() || execution == null || execution.isBlank())
            throw new IllegalArgumentException("Video execution identity is required");
        return digest(JsonUtils.toJson(List.of(tenant, execution)));
    }

    private static String canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            var sorted = new TreeMap<String, String>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), canonical(v)));
            return JsonUtils.toJson(sorted);
        }
        if (value instanceof List<?> list)
            return JsonUtils.toJson(
                    list.stream().map(VideoTaskService::canonical).toList());
        return JsonUtils.toJson(value);
    }

    private static String digest(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
