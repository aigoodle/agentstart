package io.aigoodle.completion.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Incremental framing only. Preserve original bytes (including quotes and whitespace)
 * instead of serializing HTML through a DOM. Stream prose; retain a candidate until
 * its outer element closes. The same parser drives blocking, SSE and memory.
 */
final class ChatFileParser {
    interface Handler {
        String file(String tag, String opening, String source);
        String envelope(String json);
        default boolean disabled() { return false; }
        default boolean keepVersion(String tag) { return false; }
    }

    private static final Set<String> BLOCKS = Set.of(
            "html", "body", "div", "main", "section", "article", "aside", "header", "footer", "nav",
            "ul", "ol", "dl", "form", "figure", "table", "pre", "canvas", "svg", "template", "p", "span");
    private static final Set<String> CONTROLS = Set.of(
            "human-input", "act-btn", "agent-file", "agent-image", "agent-video");
    private static final Set<String> RAW = Set.of("script", "style", "textarea", "title");
    private static final Pattern DOCUMENT = Pattern.compile("(?is)^\\s*(?:<!doctype\\s+html\\b|<html\\b).*?</html\\s*>\\s*$");
    private static final Pattern TAG = Pattern.compile("^<(/?)([a-zA-Z][\\w:.-]*)(?=[\\s/>])");
    private static final Pattern DOCTYPE = Pattern.compile("(?is)^<!doctype\\s+html\\b.*>");
    private final Handler handler;
    private final Consumer<String> output;
    private final Consumer<Boolean> progress;
    private final int threshold;
    private final StringBuilder pending = new StringBuilder();
    private final StringBuilder plain = new StringBuilder();
    private String root, raw, opening, boundary;
    private boolean bodyStarted, bodyJson;
    private int start = -1, depth, inlineBytes, ticks, closingTicks, jsonDepth;
    private boolean first = true, comment, generating, quoted, escaped, json, marker, literal;
    private char quote, delimiter;
    private int lineStart;

    ChatFileParser(int threshold, Handler handler, Consumer<String> output, Consumer<Boolean> progress) {
        this.threshold = threshold;
        this.handler = handler;
        this.output = output;
        this.progress = progress;
    }

    void push(String delta) {
        if (delta == null || delta.isEmpty()) return;
        if (handler.disabled()) {
            output.accept(delta);
            return;
        }
        for (int i = 0; i < delta.length(); i++) accept(delta.charAt(i));
        flush();
    }

    void finish() {
        if (delimiter != 0 && ticks >= 3 && closingFence()) finishCode();
        if (!pending.isEmpty()) {
            String tail = pending.toString();
            if (json) plain.append(handler.envelope(tail));
            else if (generating && !CONTROLS.contains(root == null ? "" : root)) {
                // An interrupted file is never published as a new revision.
                plain.append("\n\n[文件生成未完成，未保存新版本]\n\n");
                if (tail.getBytes(StandardCharsets.UTF_8).length >= threshold)
                    plain.append(handler.file("incomplete", "", tail));
            } else plain.append(tail);
        }
        flush();
        status(false);
    }

    private void accept(char c) {
        if (first && root == null && delimiter == 0 && start < 0 && !json && !Character.isWhitespace(c)) {
            first = false;
            json = c == '{' || c == '[';
        }
        if (json) {
            pending.append(c);
            if (escaped) escaped = false;
            else if (quoted && c == '\\') escaped = true;
            else if (c == '"') quoted = !quoted;
            else if (!quoted && (c == '[' || c == '{')) jsonDepth++;
            else if (!quoted && (c == ']' || c == '}') && --jsonDepth == 0) {
                plain.append(handler.envelope(pending.toString()));
                pending.setLength(0);
                json = false;
            }
            return;
        }
        // File wrappers contain arbitrary source code, not HTML children. A literal
        // "<script>" or "</agent-patch>" inside a JSON string cannot change framing.
        if (root != null && !bodyStarted && !Character.isWhitespace(c)) {
            bodyStarted = true;
            bodyJson = (boundary != null || root.contains("-")) && (c == '{' || c == '[');
        }
        if (bodyJson) {
            pending.append(c);
            if (escaped) escaped = false;
            else if (quoted && c == '\\') escaped = true;
            else if (c == '"') quoted = !quoted;
            else if (!quoted && (c == '{' || c == '[')) jsonDepth++;
            else if (!quoted && (c == '}' || c == ']') && --jsonDepth == 0) bodyJson = false;
            if (pending.length() == threshold && !CONTROLS.contains(root)) status(true);
            return;
        }
        if (boundary != null) {
            pending.append(c);
            if (c == '>' && pending.length() >= boundary.length()
                    && pending.substring(pending.length() - boundary.length()).equalsIgnoreCase(boundary)) {
                start = pending.length() - boundary.length();
                close();
                tagEnd();
            }
            return;
        }
        if (delimiter != 0) {
            if (delimiter == '~' && ticks < 3 && c != '~') {
                plain.append(pending);
                pending.setLength(0);
                delimiter = 0;
                accept(c);
                return;
            }
            if (marker && c == delimiter) {
                ticks++;
                pending.append(c);
                return;
            }
            marker = false;
            pending.append(c);
            if (ticks >= 3 && c == '\n' && pending.length() < ticks + 16
                    && pending.substring(ticks).strip().equalsIgnoreCase("html")) status(true);
            closingTicks = c == delimiter ? closingTicks + 1 : 0;
            if (ticks < 3) {
                if (closingTicks == ticks || c == '\n') finishCode();
            } else if (c == '\n') {
                if (closingFence()) finishCode();
                else lineStart = pending.length();
            }
            return;
        }
        if (start < 0 && root == null) {
            boolean escapedChar = literal;
            literal = c == '\\' && !literal;
            if (!escapedChar && (c == '`' || c == '~')) {
                delimiter = c;
                ticks = 1;
                marker = true;
                pending.append(c);
                return;
            }
            if (c != '<' || escapedChar) {
                if (c == '\n') first = true;
                plain.append(c);
                return;
            }
        }
        if (start < 0 && c == '<') start = pending.length();
        pending.append(c);
        if (root != null && !CONTROLS.contains(root) && pending.length() >= threshold) status(true);
        if (start < 0) return;
        if (comment) {
            if (ends("-->")) {
                comment = false;
                tagEnd();
            }
            return;
        }
        if (quote != 0) {
            if (c == quote) quote = 0;
            return;
        }
        if (c == '<' && start < pending.length() - 1 && raw == null) {
            if (root == null) {
                plain.append(pending, 0, pending.length() - 1);
                pending.setLength(1);
            }
            start = pending.length() - 1;
        }
        if (pending.length() == start + 2 && c != '/' && c != '!' && !Character.isLetter(c)) {
            tagEnd();
            return;
        }
        if (raw != null) {
            // Inside script/style only a matching closing tag has HTML semantics.
            String close = "</" + raw;
            int index = pending.length() - start - 1;
            if (index < close.length() && Character.toLowerCase(c) != close.charAt(index)) {
                start = c == '<' ? pending.length() - 1 : -1;
                return;
            }
        }
        if (pending.length() == start + 4 && ends("<!--")) comment = true;
        else if (c == '"' || c == '\'') quote = c;
        else if (c == '>') {
            tag(pending.substring(start));
            tagEnd();
        }
    }

    private void tag(String token) {
        if (root == null && DOCTYPE.matcher(token).matches()) {
            begin("html", token);
            depth = 0;
            return;
        }
        var match = TAG.matcher(token);
        if (!match.find()) return;
        String name = match.group(2).toLowerCase(Locale.ROOT);
        boolean end = !match.group(1).isEmpty();
        boolean single = token.endsWith("/>");
        if (raw != null) {
            if (end && raw.equals(name)) raw = null;
            return;
        }
        if (root == null) {
            if (end || (!BLOCKS.contains(name) && !name.contains("-"))) return;
            begin(name, token);
            if (single) close();
        } else if (!end && !single && RAW.contains(name)) raw = name;
        else if (root.equals(name)) {
            if (end && --depth <= 0) close();
            else if (!end && !single) depth++;
        }
    }

    private void begin(String name, String token) {
        root = name;
        opening = token;
        bodyStarted = false;
        if ("agent-artifact".equals(name) || "agent-patch".equals(name)) boundary = "</" + name + ">";
        depth = 1;
        if ("html".equals(root) || "agent-artifact".equals(root) || "agent-patch".equals(root)) status(true);
    }

    private void close() {
        String block = pending.toString();
        if ("agent-file".equals(root)) {
            plain.append(block.replace("<", "&lt;"));
        } else if ("agent-artifact".equals(root) || "agent-patch".equals(root)) {
            String source = block.substring(opening.length(), Math.max(opening.length(), start));
            plain.append(handler.file(root, opening, source));
        } else if (!CONTROLS.contains(root) && ("html".equals(root) || handler.keepVersion(root) || large(block))) {
            plain.append(handler.file(root, opening, block));
        } else plain.append(block);
        root = opening = boundary = null;
        pending.setLength(0);
        status(false);
    }

    private boolean large(String block) {
        int size = block.getBytes(StandardCharsets.UTF_8).length;
        if (size >= threshold || inlineBytes + size > 2L * threshold) return true;
        inlineBytes += size;
        return false;
    }

    private boolean closingFence() {
        if (lineStart <= 0 || pending.length() - lineStart < ticks) return false;
        String line = pending.substring(lineStart).strip();
        return line.length() >= ticks && line.chars().allMatch(c -> c == delimiter);
    }

    private void finishCode() {
        String block = pending.toString();
        int line = block.indexOf('\n');
        if (ticks >= 3 && line >= ticks && lineStart > line) {
            String language = block.substring(ticks, line).strip();
            String source = block.substring(line + 1, lineStart);
            boolean html = language.equalsIgnoreCase("html");
            if (((html || language.isEmpty()) && DOCUMENT.matcher(source).matches()) || (html && (handler.keepVersion("html") || large(source)))) {
                plain.append(handler.file("html", "", source));
                if (block.endsWith("\n")) plain.append('\n');
            } else plain.append(block);
        } else plain.append(block);
        lineStart = 0;
        delimiter = 0;
        closingTicks = 0;
        status(false);
        pending.setLength(0);
    }

    private void tagEnd() {
        start = -1;
        if (root == null && !pending.isEmpty()) {
            plain.append(pending);
            pending.setLength(0);
        }
    }

    private boolean ends(String text) {
        return pending.length() >= text.length()
                && pending.substring(pending.length() - text.length()).equals(text);
    }

    private void status(boolean value) {
        if (value == generating) return;
        generating = value;
        flush();
        progress.accept(value);
    }

    private void flush() {
        if (!plain.isEmpty()) {
            output.accept(plain.toString());
            plain.setLength(0);
        }
    }
}
