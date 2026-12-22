package io.aigoodle.plugin.video;

import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.artifact.VideoCaptionService;
import io.aigoodle.plugin.*;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;

/** Synchronous workflow action. Only the connector's server-side identity may read or write artifacts. */
public final class VideoCompositionPlugin implements Plugin, VideoCaptionService {
    private final PluginManifest manifest;
    private final DigitalHumanComposer composer;

    public VideoCompositionPlugin(ArtifactService artifacts) throws IOException {
        manifest = PluginManifests.load(new ClassPathResource("plugins/compose/manifest.yaml"));
        composer = new DigitalHumanComposer(artifacts);
    }

    @Override
    public ArtifactFile caption(String tenant, String owner, String artifactId, Request request) {
        try {
            return composer.caption(tenant, owner, artifactId, request);
        } catch (DigitalHumanComposer.CompositionFailure failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    @Override
    public PluginManifest manifest() {
        return manifest;
    }

    @Override
    public PluginResult execute(PluginInvocation invocation, PluginContext context) {
        if (!"compose".equals(invocation.actionId())) return PluginResult.failure("invalid_action", "不支持的编辑操作。", false);
        var inputs = invocation.inputs();
        try {
            if ("TIMELINE".equals(inputs.get("mode"))) {
                var timeline = ShortDramaTimeline.parse(inputs.get("timeline"));
                return success(composer.composeTimeline(context.identity(), timeline));
            }
            DigitalHumanComposer.Mode mode;
            try {
                mode = DigitalHumanComposer.Mode.valueOf(String.valueOf(inputs.get("mode")));
            } catch (IllegalArgumentException invalid) {
                return PluginResult.failure("invalid_mode", "请选择视频编辑方式。", false);
            }
            var edit = new DigitalHumanComposer.Edit(
                    mode,
                    inputs.get("baseId") instanceof String id ? id : null,
                    inputs.get("insertId") instanceof String id ? id : null,
                    seconds(inputs.get("start")),
                    seconds(inputs.get("end")));
            return success(composer.compose(context.identity(), edit));
        } catch (IllegalArgumentException invalid) {
            return PluginResult.failure("invalid_composition", invalid.getMessage(), false);
        } catch (DigitalHumanComposer.CompositionFailure failed) {
            return PluginResult.failure("composition_failed", failed.getMessage(), false);
        }
    }

    private static PluginResult success(ArtifactFile result) {
        var file = Map.of("artifactId", result.artifactId(), "kind", result.kind(), "url", result.url());
        return PluginResult.success(Map.of("text", "视频已合成，原片已保留。", "files", List.of(file)));
    }

    private static Double seconds(Object value) {
        if (value == null || value instanceof String s && s.isBlank()) return null;
        if (value instanceof Number n) return n.doubleValue();
        if (value instanceof String s && s.length() <= 32 && s.strip().matches("[0-9]+(?:[.][0-9]+)?"))
            return Double.valueOf(s.strip());
        throw new IllegalArgumentException("请使用秒数指定片段起止时间。");
    }
}
