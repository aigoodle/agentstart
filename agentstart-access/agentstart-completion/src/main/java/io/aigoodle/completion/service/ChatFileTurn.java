package io.aigoodle.completion.service;

import io.aigoodle.agent.api.ChatArtifactTurn;
import io.aigoodle.artifact.ChatArtifactService;
import io.aigoodle.artifact.ChatArtifactService.Ref;
import io.aigoodle.artifact.ChatArtifactService.Scope;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.completion.common.SseBridge;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Entities;
import org.jsoup.parser.Parser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Per-invocation projection. Never place this object, source bytes or signed URLs in task inputs. */
final class ChatFileTurn implements ChatArtifactTurn, ChatFileParser.Handler {
    private static final Logger LOG = LoggerFactory.getLogger(ChatFileTurn.class);
    private static final Pattern TITLE = Pattern.compile("(?is)<title(?:\\s[^>]*)?>(.{1,200}?)</title\\s*>");
    private static final Pattern BUSINESS = Pattern.compile(
            "(?i)^<([a-z][a-z0-9_.]*-[a-z0-9_.-]+)(?=[\\s/>])");
    private static final Pattern LARGE_FIELD = Pattern.compile(
            "(?i)<!doctype\\s+html|<html\\b|<agent-(?:artifact|patch)\\b|<build-panel\\b");
    private static final Map<String, String> MIME = Map.ofEntries(
            Map.entry("txt", "text/plain"), Map.entry("md", "text/markdown"), Map.entry("html", "text/html"),
            Map.entry("htm", "text/html"), Map.entry("css", "text/css"), Map.entry("csv", "text/csv"),
            Map.entry("xml", "application/xml"), Map.entry("json", "application/json"),
            Map.entry("js", "text/javascript"), Map.entry("ts", "text/plain"), Map.entry("py", "text/plain"),
            Map.entry("sql", "text/plain"), Map.entry("java", "text/plain"), Map.entry("yaml", "text/plain"),
            Map.entry("yml", "text/plain"), Map.entry("svg", "text/plain"), Map.entry("vue", "text/plain"));
    private final ChatArtifactService files;
    private final Scope scope;
    private final ChatFileContext context;
    private final int threshold;
    private final String turn = UUID.randomUUID().toString();
    private final Map<Part, String> rendered = new LinkedHashMap<>();
    private final Map<String, Ref> visible = new LinkedHashMap<>();
    private boolean edited;
    private volatile boolean disabled, noRecall;

    private record Part(String tag, String header, String source) {}

    ChatFileTurn(ChatArtifactService files, Scope scope, ChatFileContext context, int threshold) {
        this.files = files;
        this.scope = scope;
        this.context = context;
        this.threshold = threshold;
    }

    @Override public String instructions() { return disabled ? "" : context.instructions(); }
    @Override public String context(boolean memoryEnabled) { return disabled ? "" : context.load(memoryEnabled && !noRecall); }
    @Override public boolean disabled() { return disabled; }
    @Override public boolean keepVersion(String tag) { return context.keepVersion(tag); }
    @Override public void disableRecall() { noRecall = true; }
    @Override public void disableProjection() { disabled = true; disableRecall(); }

    ChatFileParser stream(Consumer<String> sink, SseBridge.Emit emitter) {
        if (disabled) return null;
        return new ChatFileParser(threshold, this, sink, active -> emitter.event(
                "artifact_progress", Map.of("status", active ? "generating" : "finished")));
    }

    @Override
    public String project(String text) {
        if (disabled || text == null || text.isEmpty()) return text;
        StringBuilder result = new StringBuilder();
        var parser = new ChatFileParser(threshold, this, result::append, ignored -> {});
        parser.push(text);
        parser.finish();
        return result.toString();
    }

    /** Some workflows stream prose from a node, then return an independent file at END. */
    synchronized String supplement(String streamed, String answer) {
        if (disabled || answer.isBlank() || streamed.contains(answer)) return "";
        String finalBody = project(answer);
        if (visible.keySet().stream().noneMatch(finalBody::contains)) return "";
        String prefix = project(streamed);
        return visible.keySet().stream().anyMatch(tag -> finalBody.contains(tag) && !prefix.contains(tag))
                ? "\n\n" + answer : "";
    }

    synchronized void linkReply(String runId, String answer) {
        if (disabled || visible.isEmpty() || answer == null) return;
        try {
            files.linkReply(scope, turn, runId, answer);
        } catch (RuntimeException failure) {
            LOG.warn("Could not index compact reply for workflow run {}", runId, failure);
        }
    }

    synchronized void recorded(String answer) {
        if (noRecall || disabled || answer == null) return;
        visible.forEach((card, ref) -> {
            if (!"incomplete".equals(ref.renderer()) && answer.contains(card)) {
                try {
                    files.enableRecall(scope, ref.refId());
                } catch (RuntimeException failure) {
                    LOG.warn("Could not mark chat artifact for recall: {}", ref.refId(), failure);
                }
            }
        });
    }

    @Override
    public synchronized String file(String tag, String opening, String source) {
        Part part = new Part(tag, opening, source);
        return rendered.computeIfAbsent(part, this::archive);
    }

    private String archive(Part part) {
        if (rendered.size() >= 32) return "\n[单次回复的文件数量超过限制]\n";
        try {
            if ("incomplete".equals(part.tag())) {
                return card(files.save(scope, turn, rendered.size(), "未完成的源码.txt", "text/plain", "incomplete",
                        "未完成的源码.txt", part.source().getBytes(StandardCharsets.UTF_8), null));
            }
            boolean patch = "agent-patch".equals(part.tag());
            String source = patch ? context.patch(part.source()) : part.source();
            if (source.isBlank()) return "\n[文件内容为空，未保存]\n";
            Ref base = context.base();
            String renderer = part.tag().contains("-") ? part.tag() : "html";
            String title = "网页";
            var matcher = TITLE.matcher(source);
            if (matcher.find()) title = Parser.unescapeEntities(matcher.group(1), false);
            var header = Jsoup.parse(part.header(), "", Parser.xmlParser()).children().first();
            if (header != null && !header.attr("title").isBlank()) title = header.attr("title");
            if (!"html".equals(renderer) && "网页".equals(title)) title = "业务卡片";
            String filename = clean(title) + ".html";
            String mime = "text/html";
            if (patch) {
                filename = base.filename();
                renderer = base.renderer();
                mime = base.mimeType();
                title = base.title();
            } else if ("agent-artifact".equals(part.tag())) {
                filename = clean(header == null ? "" : header.attr("filename"));
                String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
                mime = MIME.get(extension);
                if (mime == null) {
                    filename += ".txt";
                    mime = "text/plain";
                }
                title = filename;
                renderer = "text/html".equals(mime) ? "html" : "file";
                if ("html".equals(renderer)) {
                    String trimmed = source.strip();
                    var business = BUSINESS.matcher(trimmed);
                    if (business.find()) {
                        String name = business.group(1).toLowerCase(Locale.ROOT);
                        if (!name.startsWith("agent-") && !name.equals("human-input") && !name.equals("act-btn")
                                && trimmed.toLowerCase(Locale.ROOT).endsWith("</" + name + ">"))
                            renderer = name;
                    }
                }
            }
            boolean revision = base != null && base.mimeType().equals(mime)
                    && (base.renderer().equals(renderer) || patch);
            if (patch && edited) return "\n[本轮只允许一次局部修改，未重复提交]\n";
            if (revision && !edited && !patch && context.needsPatch())
                return "\n[仅提供了部分原文，不能用片段覆盖整个文件，请指定局部修改]\n";
            String parent = null;
            if (revision && !edited) {
                parent = base.refId();
                filename = base.filename();
            }
            if ("application/json".equals(mime)) {
                try {
                    JsonUtils.mapper().reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                            .readTree(source);
                } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
                    throw new IllegalArgumentException("JSON 文件格式无效", invalid);
                }
            }
            if ("html".equals(renderer) && source.stripLeading().matches("(?is)^(?:<!doctype\\s+html\\b|<html\\b).*")
                    && !source.toLowerCase(Locale.ROOT).contains("</html>"))
                throw new IllegalArgumentException("页面不完整");
            Ref ref = files.save(scope, turn, rendered.size(), filename, mime, renderer,
                    "html".equals(renderer) ? filename : clean(title), source.getBytes(StandardCharsets.UTF_8), parent);
            if (parent != null) edited = true;
            return card(ref);
        } catch (ChatArtifactService.VersionConflictException conflict) {
            return "\n[该文件已有新版本，请基于最新版本重试]\n";
        } catch (IllegalArgumentException invalid) {
            return "\n[文件格式或修改位置无效，未保存新版本]\n";
        } catch (RuntimeException failure) {
            LOG.warn("Chat file storage failed for turn {}", turn, failure);
            return "\n[文件存储失败，以下是未保存的源码]\n\n"
                    + "<pre>" + Entities.escape(part.source()) + "</pre>\n\n";
        }
    }

    private static String clean(String name) {
        String clean = name.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]", "_").strip();
        if (clean.isEmpty()) return "未命名文件";
        return clean.substring(0, Math.min(clean.length(), 160));
    }

    private String card(Ref ref) {
        String tag = "<agent-file data-ref-id=\"" + ref.refId() + "\" title=\""
                + clean(ref.title()).replace("&", "&amp;") + "\" data-version=\"" + ref.version()
                + "\" data-size=\"" + ref.byteSize() + "\" data-renderer=\"" + ref.renderer()
                + "\" data-mime=\"" + ref.mimeType().replace("&", "&amp;").replace("\"", "&quot;") + "\"></agent-file>";
        visible.put(tag, ref);
        return "\n\n" + tag + "\n\n";
    }

    /** Also recognize a real file in a named workflow output or a text/files plugin result. */
    @Override
    public synchronized String envelope(String json) {
        if (!json.contains("\"artifactId\"")) return json;
        try {
            Object value = JsonUtils.parse(json, Object.class);
            if (value instanceof Map<?, ?> object && Boolean.FALSE.equals(object.get("success"))) return json;
            if (value instanceof Map<?, ?> object && object.get("data") instanceof Map<?, ?> nested) {
                if (!Set.of("data", "success", "message", "code").containsAll(object.keySet())) return json;
                value = nested;
            }
            String text = "";
            List<?> entries;
            if (value instanceof Map<?, ?> map && map.get("files") instanceof List<?> list) {
                if (!Set.of("text", "files").containsAll(map.keySet())) return json;
                entries = list;
                if (map.get("text") instanceof String t) text = t;
            } else if (value instanceof Map<?, ?> map && map.containsKey("artifactId")) entries = List.of(value);
            else if (value instanceof List<?> list) entries = list;
            else if (value instanceof Map<?, ?> map && map.size() == 1) entries = List.copyOf(map.values());
            else return json;
            if (entries.isEmpty() || entries.size() > 32) return json;
            Set<String> ids = new LinkedHashSet<>();
            for (Object entry : entries) {
                if (!(entry instanceof Map<?, ?> file) || !(file.get("artifactId") instanceof String id)
                        || Set.of("image", "video", "audio").contains(String.valueOf(file.get("kind")))) return json;
                if (!Set.of("artifactId", "filename", "title", "kind", "mimeType", "byteSize", "status",
                        "url", "previewUrl", "downloadUrl").containsAll(file.keySet())) return json;
                ids.add(id);
            }
            var result = new StringBuilder(text.isBlank() || text.stripLeading().startsWith("{")
                    ? text : project(text));
            for (String id : ids) {
                var part = new Part("stored", "", id);
                result.append(rendered.computeIfAbsent(part, key -> card(files.bind(scope, turn, rendered.size(), id))));
            }
            return result.toString();
        } catch (RuntimeException invalidOrUnbound) {
            return json;
        }
    }

    /** Avoid sending a second copy in node/agent events. This never mutates actual workflow variables. */
    synchronized Map<String, Object> fields(Map<String, Object> fields) {
        if (disabled || fields == null) return fields;
        var copy = new LinkedHashMap<String, Object>();
        fields.forEach((key, value) -> copy.put(key, preview(value)));
        return copy;
    }

    private Object preview(Object value) {
        if (value instanceof String s && (LARGE_FIELD.matcher(s).find()
                || (s.indexOf('<') >= 0 && s.getBytes(StandardCharsets.UTF_8).length >= threshold))) {
            for (var entry : rendered.entrySet()) {
                if (s.equals(entry.getKey().source())) return entry.getValue().strip();
            }
            return "[内容已省略，请查看聊天回复]";
        }
        if (value instanceof Map<?, ?> map) {
            var copy = new LinkedHashMap<Object, Object>();
            map.forEach((k, v) -> copy.put(k, preview(v)));
            return copy;
        }
        if (value instanceof List<?> list) return list.stream().map(this::preview).toList();
        return value;
    }
}
