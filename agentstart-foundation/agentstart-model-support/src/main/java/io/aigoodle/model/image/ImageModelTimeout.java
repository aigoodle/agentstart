package io.aigoodle.model.image;

import java.time.Duration;
import java.util.Map;

/** Local transport option; never forward it in a provider request body. */
public final class ImageModelTimeout {
    public static final int DEFAULT_SECONDS = 150;
    public static final int MAX_SECONDS = 600;

    private ImageModelTimeout() {}

    public static Duration resolve(Map<String, Object> parameters) {
        Object raw = parameters.get("timeoutSeconds");
        if (raw == null) return Duration.ofSeconds(DEFAULT_SECONDS);
        if (!(raw instanceof Number value)
                || !Double.isFinite(value.doubleValue())
                || value.doubleValue() != value.longValue()
                || value.longValue() < 1
                || value.longValue() > MAX_SECONDS) throw new IllegalArgumentException("生成超时必须为 1–600 秒的整数");
        return Duration.ofSeconds(((Number) raw).longValue());
    }
}
