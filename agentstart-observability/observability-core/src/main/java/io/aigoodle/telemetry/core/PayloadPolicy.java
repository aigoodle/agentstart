package io.aigoodle.telemetry.core;

import java.util.*;

/** Full immutable JSON snapshots with secret redaction; never invokes arbitrary toString or subscribes to streams. */
public final class PayloadPolicy {
    private static final Set<String> SECRET = Set.of(
            "password",
            "secret",
            "authorization",
            "cookie",
            "set_cookie",
            "proxy_authorization",
            "apikey",
            "api_key",
            "credential",
            "credentials",
            "access_token",
            "refresh_token",
            "token");

    public Map<String, Object> snapshot(Map<String, Object> value) {
        return map(value == null ? Map.of() : value, new IdentityHashMap<>());
    }

    private Map<String, Object> map(Map<?, ?> value, IdentityHashMap<Object, Boolean> path) {
        if (path.put(value, true) != null) return Map.of("_circular_reference", true);
        Map<String, Object> copy = new LinkedHashMap<>();
        value.forEach((k, v) -> {
            String key = String.valueOf(k);
            String normalized = key.toLowerCase(Locale.ROOT).replace('-', '_');
            String compact = normalized.replace("_", "");
            Object headerName = value.get("name");
            boolean secretHeader = headerName instanceof String name
                    && Set.of(
                                    "authorization",
                                    "proxy-authorization",
                                    "cookie",
                                    "set-cookie",
                                    "x-api-key",
                                    "api-key",
                                    "x-auth-token")
                            .contains(name.toLowerCase(Locale.ROOT));
            copy.put(
                    key,
                    SECRET.contains(normalized)
                                    || compact.endsWith("apikey")
                                    || compact.endsWith("password")
                                    || compact.endsWith("secret")
                                    || compact.endsWith("accesstoken")
                                    || compact.endsWith("refreshtoken")
                                    || compact.endsWith("bearertoken")
                                    || compact.endsWith("authtoken")
                                    || compact.endsWith("resumetoken")
                                    || compact.endsWith("formtoken")
                                    || compact.endsWith("apitoken")
                                    || compact.contains("credential")
                                    || (secretHeader && key.equals("value"))
                            ? "[REDACTED]"
                            : value(v, path));
        });
        path.remove(value);
        return Collections.unmodifiableMap(copy);
    }

    private Object value(Object v, IdentityHashMap<Object, Boolean> path) {
        if (v == null || v instanceof Number || v instanceof Boolean || v instanceof String) return v;
        if (v instanceof UUID || v instanceof java.time.temporal.TemporalAccessor || v instanceof Enum<?>)
            return String.valueOf(v);
        if (v instanceof Map<?, ?> m) return map(m, path);
        if (v instanceof Iterable<?> items) {
            if (path.put(v, true) != null) return "[circular-reference]";
            List<Object> copy = new ArrayList<>();
            for (Object item : items) copy.add(value(item, path));
            path.remove(v);
            return Collections.unmodifiableList(copy);
        }
        if (v.getClass().isArray()) {
            if (path.put(v, true) != null) return "[circular-reference]";
            List<Object> copy = new ArrayList<>();
            for (int i = 0; i < java.lang.reflect.Array.getLength(v); i++)
                copy.add(value(java.lang.reflect.Array.get(v, i), path));
            path.remove(v);
            return Collections.unmodifiableList(copy);
        }
        return "[" + v.getClass().getSimpleName() + "]";
    }
}
