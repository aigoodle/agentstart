package io.aigoodle.plugin.runtime;

import io.aigoodle.artifact.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.execution.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Generation is journaled once; storage completion is the gate before publishing node outputs. */
public final class PluginArtifactRecorder {
    private final ArtifactService artifacts;

    public PluginArtifactRecorder(ArtifactService artifacts) {
        this.artifacts = artifacts;
    }

    private record Output(Map<String, Object> value, String kind) {}

    public static boolean hasFiles(Object output) {
        return !outputs(output).isEmpty();
    }

    private static List<Output> outputs(Object output) {
        if (!(output instanceof Map<?, ?> data)) return List.of();
        var files = new ArrayList<Output>();
        if (data.get("images") instanceof List<?> list)
            for (var image : list) {
                if (image instanceof Map<?, ?> map) files.add(media(map, "image/png", "image.png", "image"));
                else if (image instanceof String url)
                    files.add(media(Map.of("url", url), "image/png", "image.png", "image"));
            }
        if (files.isEmpty() && data.get("imageUrl") instanceof String url)
            files.add(media(Map.of("url", url), "image/png", "image.png", "image"));
        if (data.get("videoUrl") instanceof String url)
            files.add(media(Map.of("url", url), "video/mp4", "video.mp4", "video"));
        if (data.get("files") instanceof List<?> list)
            for (var file : list)
                if (file instanceof Map<?, ?> map)
                    files.add(media(map, "application/octet-stream", "output.bin", "file"));
        var unique = new LinkedHashMap<String, Output>();
        for (var file : files)
            if (file.value().get("url") instanceof String url && !url.isBlank()) unique.putIfAbsent(url, file);
        return List.copyOf(unique.values());
    }

    public List<String> record(ConnectorExecutionRequest request, Object output) {
        var ids = new ArrayList<String>();
        var identity = request.context();
        String prompt = request.arguments().get("prompt") instanceof String value ? value : "";
        String title = prompt.isBlank() ? "生成成果" : prompt.substring(0, Math.min(prompt.length(), 80));
        var files = outputs(output);
        for (int i = 0; i < files.size(); i++) {
            var file = files.get(i).value();
            String existing = file.get("artifactId") instanceof String saved
                    ? saved
                    : artifacts.resolveId(identity.tenantId(), identity.userId(), (String) file.get("url"));
            if (existing != null) {
                artifacts.file(identity.tenantId(), identity.userId(), existing);
                ids.add(existing);
                continue;
            }
            ids.add(artifacts
                    .register(
                            identity.tenantId(),
                            identity.userId(),
                            Objects.toString(identity.attributes().get("conversationId"), null),
                            identity.executionId(),
                            identity.runId(),
                            identity.nodeId(),
                            request.connector().connectorId(),
                            Integer.toString(i),
                            text(file, "title", title),
                            text(file, "filename", "output.bin"),
                            text(file, "mimeType", "application/octet-stream"),
                            (String) file.get("url"),
                            Objects.toString(identity.attributes().get("appId"), identity.agentId()))
                    .id());
        }
        return ids;
    }

    public ConnectorResult restore(ConnectorExecutionRequest request, String version) {
        var c = request.context();
        String json = artifacts.generation(
                c.tenantId(), c.userId(), c.executionId(), source(request, version), hash(request.arguments()));
        if (json == null) return null;
        if ("CANCEL".equals(c.attributes().get("pluginTaskOperation")))
            return ConnectorResult.success(Map.of("status", "CANCELLED"));
        var saved = JsonUtils.parse(json, ConnectorResult.class);
        if (Integer.valueOf(3).equals(saved.metadata().get("artifactContractVersion"))) return saved;
        return archive(request, saved, version);
    }

    public ConnectorResult complete(ConnectorExecutionRequest request, ConnectorResult result, String version) {
        if (outputs(result.data()).isEmpty()) return result;
        var c = request.context();
        var metadata = new LinkedHashMap<>(result.metadata());
        metadata.remove("artifactContractVersion");
        artifacts.rememberGeneration(
                c.tenantId(),
                c.userId(),
                c.executionId(),
                source(request, version),
                hash(request.arguments()),
                JsonUtils.toJson(new ConnectorResult(
                        result.success(), result.data(), result.content(), result.error(), metadata)));
        return archive(request, result, version);
    }

    private ConnectorResult archive(ConnectorExecutionRequest request, ConnectorResult result, String version) {
        var c = request.context();
        var ids = record(request, result.data());
        var files = outputs(result.data());
        var rows = ids.stream()
                .map(id -> artifacts.get(c.tenantId(), c.userId(), id))
                .toList();
        if (rows.stream().anyMatch(a -> a.status().equals("FAILED")))
            return ConnectorResult.failure("artifact_storage_failed", "生成已完成，文件存储失败。请重试成果转存，不要重新生成。", false);
        if (rows.stream().anyMatch(a -> !a.status().equals("READY"))) {
            return new ConnectorResult(
                    true,
                    null,
                    List.of(),
                    null,
                    Map.of(
                            "status",
                            "PENDING",
                            "phase",
                            "STORING",
                            "artifactIds",
                            ids,
                            "pluginTask",
                            Map.of(
                                    "pluginVersion",
                                    version,
                                    "artifactTransfer",
                                    true,
                                    "task",
                                    Map.of(
                                            "id",
                                            ids.getFirst(),
                                            "state",
                                            Map.of("status", "STORING", "artifactIds", ids),
                                            "nextPollAt",
                                            Instant.now().plusSeconds(2).toString()))));
        }
        var replacements = new LinkedHashMap<String, String>();
        var managed = new ArrayList<Map<String, Object>>();
        var images = new ArrayList<Map<String, Object>>();
        Map<String, Object> video = null;
        for (int i = 0; i < ids.size(); i++) {
            var file = artifacts.file(c.tenantId(), c.userId(), ids.get(i));
            var map = new LinkedHashMap<String, Object>();
            map.put("artifactId", file.artifactId());
            map.put("filename", file.filename());
            map.put("kind", file.kind());
            map.put("mimeType", file.mimeType());
            map.put("byteSize", file.byteSize());
            map.put("status", "READY");
            map.put("url", file.url());
            map.put("previewUrl", file.previewUrl());
            map.put("downloadUrl", file.downloadUrl());
            if (files.get(i).value().get("size") instanceof String size) map.put("size", size);
            replacements.put((String) files.get(i).value().get("url"), file.url());
            managed.add(map);
            if ("image".equals(files.get(i).kind())) images.add(map);
            if ("video".equals(files.get(i).kind())) video = map;
        }
        @SuppressWarnings("unchecked")
        var data = new LinkedHashMap<>((Map<String, Object>) replace(result.data(), replacements));
        data.put("files", managed);
        if (!images.isEmpty()) {
            data.put("images", images);
            data.put("imageUrl", images.getFirst().get("url"));
        }
        if (video != null) {
            data.put("video", video);
            data.put("videoUrl", video.get("url"));
        }
        var metadata = new LinkedHashMap<String, Object>();
        result.metadata().forEach((key, value) -> metadata.put(key, replace(value, replacements)));
        metadata.put("artifactIds", ids);
        metadata.put("artifactContractVersion", 3);
        var content = result.content().stream()
                .map(block -> JsonUtils.convert(
                        replace(JsonUtils.convert(block, Map.class), replacements), ConnectorContent.class))
                .toList();
        var compact = io.aigoodle.common.util.ArtifactMessages.compact(data);
        var finalResult = new ConnectorResult(true, compact == null ? data : compact, List.of(), null, metadata);
        artifacts.finishGeneration(
                c.tenantId(), c.userId(), c.executionId(), source(request, version), JsonUtils.toJson(finalResult));
        return finalResult;
    }

    private static Object replace(Object value, Map<String, String> replacements) {
        if (value instanceof String s) {
            for (var item : replacements.entrySet()) s = s.replace(item.getKey(), item.getValue());
            return s;
        }
        if (value instanceof List<?> list)
            return list.stream().map(v -> replace(v, replacements)).toList();
        if (value instanceof Map<?, ?> map) {
            var result = new LinkedHashMap<String, Object>();
            map.forEach((k, v) -> result.put(k.toString(), replace(v, replacements)));
            return result;
        }
        return value;
    }

    private static String source(ConnectorExecutionRequest r, String version) {
        return r.connector().connectorId() + ":" + r.actionId() + ":" + version;
    }

    private static String hash(Object value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(canonical(value).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            var sorted = new TreeMap<String, String>();
            map.forEach((k, v) -> sorted.put(k.toString(), canonical(v)));
            return JsonUtils.toJson(sorted);
        }
        if (value instanceof List<?> list)
            return JsonUtils.toJson(
                    list.stream().map(PluginArtifactRecorder::canonical).toList());
        return JsonUtils.toJson(value);
    }

    private static String text(Map<?, ?> m, String key, String fallback) {
        return m.get(key) instanceof String s ? s : fallback;
    }

    private static Output media(Map<?, ?> map, String mime, String filename, String kind) {
        var result = new LinkedHashMap<String, Object>();
        map.forEach((k, v) -> result.put(k.toString(), v));
        result.putIfAbsent("mimeType", mime);
        result.putIfAbsent("filename", filename);
        return new Output(result, kind);
    }
}
