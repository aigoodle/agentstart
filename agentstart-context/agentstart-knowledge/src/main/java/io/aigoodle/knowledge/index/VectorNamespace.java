package io.aigoodle.knowledge.index;

import io.aigoodle.knowledge.entity.DatasetEntity;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Includes tenant and full dataset ID; sanitization cannot collapse distinct resources. */
public final class VectorNamespace {
    private VectorNamespace() {}

    public static String suffix(DatasetEntity dataset) {
        return "as21_"
                + UUID.nameUUIDFromBytes(((dataset.getTenantId() == null ? "default" : dataset.getTenantId()) + ":"
                                        + dataset.getId())
                                .getBytes(StandardCharsets.UTF_8))
                        .toString()
                        .replace("-", "");
    }
}
