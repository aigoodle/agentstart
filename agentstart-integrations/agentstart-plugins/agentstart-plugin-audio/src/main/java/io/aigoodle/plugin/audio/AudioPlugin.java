package io.aigoodle.plugin.audio;

import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.util.AudioFormat;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.speech.SpeechModel;
import io.aigoodle.model.speech.SpeechModelService;
import io.aigoodle.plugin.Plugin;
import io.aigoodle.plugin.PluginContext;
import io.aigoodle.plugin.PluginInvocation;
import io.aigoodle.plugin.PluginManifest;
import io.aigoodle.plugin.PluginManifests;
import io.aigoodle.plugin.PluginResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;

/** 合成和转写共用租户模型、成果权限与工具输出契约。 */
public final class AudioPlugin implements Plugin {
    private final PluginManifest manifest;
    private final SpeechModelService models;
    private final ArtifactService artifacts;

    public AudioPlugin(SpeechModelService models, ArtifactService artifacts) throws IOException {
        this.models = models;
        this.artifacts = artifacts;
        manifest = PluginManifests.load(new ClassPathResource("plugins/audio/manifest.yaml"));
    }

    @Override
    public PluginManifest manifest() {
        return manifest;
    }

    @Override
    public PluginResult execute(PluginInvocation invocation, PluginContext context) {
        var identity = context.identity();
        if (artifacts == null || identity.userId() == null || identity.userId().isBlank()) {
            throw new IllegalStateException("音频插件需要登录用户及成果存储服务");
        }
        var inputs = invocation.inputs();
        return switch (invocation.actionId()) {
            case "synthesize" -> synthesize(identity, inputs, model(inputs, context, "ttsModel"));
            case "transcribe" -> transcribe(identity, inputs, model(inputs, context, "sttModel"));
            default -> throw new IllegalArgumentException("未知音频操作");
        };
    }

    private PluginResult synthesize(ConnectorExecutionContext owner, Map<String, Object> inputs, Map<?, ?> model) {
        var request = new SpeechModel.Synthesis(
                string(inputs, "text", ""),
                string(inputs, "voice", ""),
                Double.parseDouble(string(inputs, "speed", "1")),
                string(inputs, "format", "wav"),
                string(inputs, "instructions", ""));
        byte[] audio = models.synthesize(owner.tenantId(), model, request);
        var format = AudioFormat.detect(audio);
        var file = save(owner, "语音合成", "speech." + format.extension(), format.mime(), audio);
        return result("已生成语音文件。", file);
    }

    private PluginResult transcribe(ConnectorExecutionContext owner, Map<String, Object> inputs, Map<?, ?> model) {
        String export = string(inputs, "export", "txt");
        if (!Set.of("txt", "md", "none").contains(export)) throw new IllegalArgumentException("不支持的转写导出格式");
        var request =
                new SpeechModel.Transcription(readAudio(owner, inputs.get("audio")), string(inputs, "language", ""));
        String text = models.transcribe(owner.tenantId(), model, request);
        if ("none".equals(export)) return PluginResult.success(Map.of("text", text, "files", List.of()));
        var file = save(
                owner,
                "语音转写",
                "transcript." + export,
                "md".equals(export) ? "text/markdown" : "text/plain",
                text.getBytes(StandardCharsets.UTF_8));
        return result(text, file);
    }

    /** 可直接绑定上游 files。多文件必须先选定一个，绝不把 URL 当下载指令。 */
    private byte[] readAudio(ConnectorExecutionContext owner, Object value) {
        if (value instanceof List<?> list && list.size() == 1) value = list.getFirst();
        if (value instanceof Map<?, ?> map) value = map.get("artifactId");
        if (!(value instanceof String id) || !id.matches("[1-9][0-9]{0,18}|[a-f0-9]{64}")) {
            throw new IllegalArgumentException("请上传或选择一个音频成果文件");
        }
        var file = artifacts.get(owner.tenantId(), owner.userId(), id);
        if (!"READY".equals(file.status())
                || !"audio".equals(file.kind())
                || file.byteSize() < 1
                || file.byteSize() > AudioFormat.MAX_BYTES) {
            throw new IllegalArgumentException("需要已归档且不超过 20 MiB 的音频");
        }
        try (var stream = artifacts.open(owner.tenantId(), owner.userId(), id, 0, file.byteSize())) {
            byte[] data = stream.readNBytes((int) file.byteSize() + 1);
            if (data.length != file.byteSize()) throw new IllegalStateException("音频文件长度不符");
            return data;
        } catch (IOException failed) {
            throw new IllegalStateException("读取音频失败", failed);
        }
    }

    private ArtifactFile save(ConnectorExecutionContext owner, String title, String name, String mime, byte[] data) {
        var origin = new ArtifactService.LocalOrigin(
                Objects.toString(owner.attributes().get("appId"), owner.agentId()),
                owner.executionId(),
                owner.runId(),
                owner.nodeId());
        return artifacts.storeBytes(
                owner.tenantId(),
                owner.userId(),
                Objects.toString(owner.attributes().get("conversationId"), null),
                manifest.id(),
                title,
                name,
                mime,
                data,
                origin);
    }

    private static PluginResult result(String text, ArtifactFile file) {
        var entry = Map.of("artifactId", file.artifactId(), "kind", file.kind(), "url", file.url());
        return PluginResult.success(Map.of("text", text, "files", List.of(entry)));
    }

    private static Map<?, ?> model(Map<String, Object> inputs, PluginContext context, String field) {
        Object value = inputs.get("model");
        if (value == null || value instanceof Map<?, ?> empty && empty.isEmpty())
            value = context.configuration().get(field);
        if (value == null) return Map.of();
        if (value instanceof Map<?, ?> reference) return reference;
        throw new IllegalArgumentException("请从模型管理中选择语音模型");
    }

    private static String string(Map<String, Object> inputs, String name, String fallback) {
        String value = Objects.toString(inputs.get(name), "").strip();
        return value.isEmpty() ? fallback : value;
    }
}
