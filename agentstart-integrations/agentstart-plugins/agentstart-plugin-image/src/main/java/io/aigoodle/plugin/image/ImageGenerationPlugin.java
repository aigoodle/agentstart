package io.aigoodle.plugin.image;

import io.aigoodle.model.image.ImageModelService;
import io.aigoodle.plugin.*;
import java.io.IOException;
import java.net.URI;
import java.util.*;
import org.springframework.core.io.ClassPathResource;

/** Tenant model credentials are resolved by the host, never taken from workflow JSON. */
public final class ImageGenerationPlugin implements Plugin {
    private final PluginManifest manifest;
    private final ImageModelService models;
    private io.aigoodle.artifact.ArtifactService artifacts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setArtifacts(io.aigoodle.artifact.ArtifactService artifacts) {
        this.artifacts = artifacts;
    }

    private void collectReferences(Object value, List<String> target, PluginContext context) {
        if (value instanceof List<?> list) {
            for (var item : list) collectReferences(item, target, context);
            return;
        }
        String id = value instanceof Map<?, ?> file && file.get("artifactId") instanceof String saved
                ? saved
                : value instanceof String text
                        ? artifacts == null
                                ? io.aigoodle.artifact.ArtifactService.referenceId(text)
                                : artifacts.resolveId(
                                        context.identity().tenantId(),
                                        context.identity().userId(),
                                        text)
                        : value instanceof Map<?, ?> file && file.get("url") instanceof String text
                                ? artifacts == null
                                        ? io.aigoodle.artifact.ArtifactService.referenceId(text)
                                        : artifacts.resolveId(
                                                context.identity().tenantId(),
                                                context.identity().userId(),
                                                text)
                                : null;
        if (id != null) {
            if (artifacts == null) throw new IllegalArgumentException("成果文件存储服务不可用");
            var file = artifacts.file(
                    context.identity().tenantId(), context.identity().userId(), id);
            if (!"image".equals(file.kind())) throw new IllegalArgumentException("参考文件必须是图片");
            target.add(artifacts.providerUrl(
                    context.identity().tenantId(), context.identity().userId(), id));
            return;
        }
        collect(value, target);
    }

    public ImageGenerationPlugin(ImageModelService models) throws IOException {
        this.models = models;
        manifest = PluginManifests.load(new ClassPathResource("plugins/image/manifest.yaml"));
    }

    @Override
    public PluginManifest manifest() {
        return manifest;
    }

    @Override
    public PluginResult execute(PluginInvocation invocation, PluginContext context) {
        if (!"generate".equals(invocation.actionId())) throw new IllegalArgumentException("Unknown image action");
        var inputs = invocation.inputs();
        if (!(inputs.get("prompt") instanceof String prompt) || prompt.isBlank() || prompt.length() > 10000)
            throw new IllegalArgumentException("Image prompt must contain 1–10000 characters");
        String mode = String.valueOf(inputs.getOrDefault("mode", "TEXT_TO_IMAGE"));
        if (!Set.of("TEXT_TO_IMAGE", "IMAGE_TO_IMAGE").contains(mode))
            throw new IllegalArgumentException("Unsupported image generation mode");
        var references = new ArrayList<String>();
        if ("IMAGE_TO_IMAGE".equals(mode)) {
            collectReferences(inputs.get("referenceImages"), references, context);
            if (references.size() > 14) throw new IllegalArgumentException("最多支持 14 张参考图片");
        }
        Object selected = inputs.get("model");
        if (emptyModel(selected)) selected = context.configuration().get("defaultModel");
        if (emptyModel(selected)) throw new IllegalArgumentException("请选择图片模型，或在插件管理中设置默认图片模型");
        var endpoint = models.resolve(context.identity().tenantId(), map(selected));
        var parameters = new LinkedHashMap<String, Object>();
        for (String key : List.of("size", "seed", "watermark", "timeoutSeconds"))
            if (inputs.get(key) != null && !"".equals(inputs.get(key))) parameters.put(key, inputs.get(key));
        io.aigoodle.model.image.ImageModelTimeout.resolve(parameters);
        return PluginResult.success(models.create(endpoint).generate(prompt, references, parameters));
    }

    private static boolean emptyModel(Object value) {
        if (value == null) return true;
        if (!(value instanceof Map<?, ?> selection)) return false;
        return List.of("modelId", "providerName", "modelName").stream()
                .allMatch(key -> selection.get(key) == null
                        || String.valueOf(selection.get(key)).isBlank());
    }

    private static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?> source)) throw new IllegalArgumentException("Select an image model");
        var result = new LinkedHashMap<String, Object>();
        source.forEach((key, item) -> result.put(String.valueOf(key), item));
        return result;
    }

    /** Accept a file, file array, URL or URL array resolved from upstream variables. */
    static void collect(Object value, List<String> target) {
        if (value == null || "".equals(value)) return;
        if (value instanceof List<?> list) {
            if (list.size() > 14) throw new IllegalArgumentException("Too many reference images");
            for (Object item : list) {
                if (item instanceof List<?>)
                    throw new IllegalArgumentException("Nested reference arrays are unsupported");
                collect(item, target);
            }
        } else if (value instanceof Map<?, ?> file) {
            Object url = file.get("url");
            if (url == null) url = file.get("remoteUrl");
            if (!(url instanceof String))
                throw new IllegalArgumentException("Reference file needs an accessible image URL");
            collect(url, target);
        } else if (value instanceof String url) {
            url = url.trim();
            if (url.startsWith("data:image/") && url.contains(";base64,")) {
                if (url.length() > 28_000_000) throw new IllegalArgumentException("Reference image is too large");
            } else {
                URI uri = URI.create(url);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                    throw new IllegalArgumentException("Reference image must be an HTTPS URL or image data URL");
            }
            target.add(url);
        } else throw new IllegalArgumentException("Unsupported reference image value");
    }
}
