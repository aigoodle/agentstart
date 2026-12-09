package io.aigoodle.workflow.variable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders templates containing {@code {{#namespace.field#}}} references against a
 * {@link VariablePool}, the same placeholder syntax Dify uses. Missing references
 * resolve to an empty string.
 */
public final class VariableResolver {

    private static final Pattern REF = Pattern.compile("\\{\\{#\\s*([a-zA-Z0-9_\\-.\\[\\]]+)\\s*#}}");

    private VariableResolver() {}

    public static String render(String template, VariablePool pool) {
        return render(template, pool, java.util.Map.of());
    }

    /** Saved prompt templates also allow unqualified variables such as {{#question#}}. */
    public static String render(String template, VariablePool pool, java.util.Map<String, Object> fallback) {
        if (template == null || template.isEmpty()) {
            return template;
        }
        Matcher m = REF.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String path = m.group(1);
            Object value = pool.get(path);
            if (value == null) value = fallback.get(path);
            String rendered = path.contains("[]") ? projectionText(value) : value == null ? "" : jsonText(value);
            m.appendReplacement(sb, Matcher.quoteReplacement(rendered));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static Object resolveValue(String template, VariablePool pool) {
        if (template != null) {
            var matcher = REF.matcher(template);
            if (matcher.matches()) {
                Object value = pool.get(matcher.group(1));
                if (value instanceof java.util.Map<?, ?> || value instanceof java.util.List<?>) return value;
            }
        }
        return render(template, pool);
    }

    private static String jsonText(Object value) {
        return value instanceof java.util.Map<?, ?> || value instanceof java.util.List<?>
                ? io.aigoodle.common.util.JsonUtils.toJson(value)
                : String.valueOf(value);
    }

    private static String projectionText(Object value) {
        if (value == null) return "";
        if (value instanceof Iterable<?> items) {
            java.util.List<String> texts = new java.util.ArrayList<>();
            for (Object item : items) {
                String text = projectionText(item);
                if (!text.isEmpty()) texts.add(text);
            }
            return String.join("\n\n", texts);
        }
        return String.valueOf(value);
    }

    /** True if the template references at least one variable. */
    public static boolean hasReferences(String template) {
        return template != null && REF.matcher(template).find();
    }
}
