package io.aigoodle.ai.util;
/** Snapshots JSON extension values so cached requests cannot be changed by another caller. */
public final class ValueData {
    private ValueData() {}

    public static java.util.Map<String, Object> snapshot(java.util.Map<String, ?> source) {
        return map(source, 0);
    }

    private static java.util.Map<String, Object> map(java.util.Map<String, ?> source, int depth) {
        var result = new java.util.LinkedHashMap<String, Object>();
        if (source != null)
            source.forEach((key, value) -> result.put(java.util.Objects.requireNonNull(key), freeze(value, depth + 1)));
        return java.util.Collections.unmodifiableMap(result);
    }

    private static Object freeze(Object value, int depth) {
        if (depth > 64) throw new IllegalArgumentException("Extension data exceeds nesting limit");
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Number)
            return value;
        if (value instanceof java.util.Map<?, ?> values) {
            var typed = new java.util.LinkedHashMap<String, Object>();
            values.forEach((key, item) -> {
                if (!(key instanceof String name))
                    throw new IllegalArgumentException("Extension data requires string keys");
                typed.put(name, item);
            });
            return map(typed, depth);
        }
        if (value instanceof java.util.Collection<?> values) {
            var items = new java.util.ArrayList<Object>();
            values.forEach(item -> items.add(freeze(item, depth + 1)));
            return java.util.Collections.unmodifiableList(items);
        }
        if (value instanceof Enum<?> item) return item.name();
        throw new IllegalArgumentException("Extension values must be JSON data, received: "
                + value.getClass().getName());
    }
}
