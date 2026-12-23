package io.aigoodle.tool;

import io.aigoodle.common.util.JsonUtils;
import java.net.URI;
import java.util.*;

/** Platform-owned output guidance. Never forwarded as plugin invocation arguments. */
public record ToolResultPresentation(String format, String instructions) {
    public ToolResultPresentation {
        format = format == null || format.isBlank() ? "DEFAULT" : format.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("DEFAULT", "IMAGE_PREVIEW").contains(format))
            throw new IllegalArgumentException("Unsupported tool result format: " + format);
        instructions = instructions == null ? "" : instructions.trim();
        if (instructions.length() > 8000)
            throw new IllegalArgumentException("Tool result instructions exceed 8000 characters");
    }

    public String guidance() {
        return (format.equals("IMAGE_PREVIEW")
                        ? "Show completed images using the registered HTML component tag "
                                + "<agent-image src=\"IMAGE_URL\" alt=\"description\"></agent-image>. "
                                + "Use the supplied presentation.html fragments verbatim when available. "
                                + "Do not replace them with Markdown images or ordinary 'click to view' links. "
                                + "Always use an explicit closing tag. Only src, alt and optional title attributes are supported; "
                                + "escape HTML attribute values and do not add scripts, event handlers or raw plugin HTML. "
                                + "Keep managed /agent-start/artifacts/... references relative; never invent a host, prefix or image URL. "
                                + "Emit the tag directly, without a code fence or escaping the whole tag as text. "
                                + "If no completed image exists, report that honestly. "
                        : "")
                + instructions;
    }

    public Object present(Object result) {
        var presentation = new LinkedHashMap<String, Object>();
        presentation.put("format", format);
        presentation.put("instructions", guidance());
        if (format.equals("IMAGE_PREVIEW")) {
            Object data = result;
            if (result instanceof String text) {
                try {
                    data = JsonUtils.parseMap(text);
                } catch (RuntimeException ignored) {
                    /* Plain-text tool result. */
                }
            }
            var images = new LinkedHashSet<String>();
            collect(data, images, 0);
            presentation.put("component", "agent-image");
            presentation.put("version", 1);
            presentation.put(
                    "html",
                    images.stream()
                            .limit(8)
                            .map(url ->
                                    "<agent-image src=\"" + escapeAttribute(url) + "\" alt=\"生成的图片\"></agent-image>")
                            .toList());
        }
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("data", result);
        envelope.put("presentation", presentation);
        return envelope;
    }

    private static String escapeAttribute(String value) {
        return value.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private static void collect(Object data, Set<String> images, int depth) {
        if (depth > 3 || images.size() >= 8 || !(data instanceof Map<?, ?> map)) return;
        Object status = map.get("status");
        if (status != null
                && !Set.of("READY", "SUCCEEDED", "SUCCESS", "COMPLETED").contains(status.toString())) return;
        add(map.get("imageUrl"), images);
        for (String field : List.of("images", "files")) {
            if (!(map.get(field) instanceof List<?> files)) continue;
            for (Object file : files) {
                if (file instanceof Map<?, ?> image) {
                    if (field.equals("files")
                            && !"image".equals(image.get("kind"))
                            && !String.valueOf(image.get("mimeType")).startsWith("image/")) continue;
                    if (image.get("status") != null && !"READY".equals(image.get("status"))) continue;
                    String id = String.valueOf(image.get("artifactId"));
                    add(
                            id.matches("(?:[1-9][0-9]{0,18}|[a-f0-9]{64})")
                                    ? "/agent-start/artifacts/" + id + "/content"
                                    : image.get("url"),
                            images);
                } else if (field.equals("images")) add(file, images);
            }
        }
        collect(map.get("data"), images, depth + 1);
    }

    private static void add(Object value, Set<String> images) {
        if (!(value instanceof String url) || url.length() > 8192 || images.size() >= 8) return;
        try {
            URI uri = URI.create(url);
            var match = java.util.regex.Pattern.compile(
                            "^/(?:chatapi/)?agent-start/artifacts/((?:[1-9][0-9]{0,18}|[a-f0-9]{64}))/content$")
                    .matcher(uri.getPath() == null ? "" : uri.getPath());
            if (match.matches()) url = "/agent-start/artifacts/" + match.group(1) + "/content";
            else if (!Set.of("https", "http").contains(String.valueOf(uri.getScheme()))
                    || uri.getHost() == null
                    || uri.getUserInfo() != null) return;
            if (url.contains("<") || url.contains(">") || url.contains("\n") || url.contains("\r")) return;
            images.add(url);
        } catch (IllegalArgumentException ignored) {
            /* Invalid links are not image previews. */
        }
    }
}
