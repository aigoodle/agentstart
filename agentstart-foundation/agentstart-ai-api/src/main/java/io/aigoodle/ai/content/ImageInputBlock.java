package io.aigoodle.ai.content;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Base64;
import java.util.Objects;

/**
 * Request-only image. Observations and audit JSON contain its type and MIME only.
 * The provider adapter encodes it at the last possible moment.
 */
public final class ImageInputBlock implements ContentBlock {
    private final String mediaType;

    @JsonIgnore
    private final byte[] bytes;

    public ImageInputBlock(String mediaType, byte[] bytes) {
        this.mediaType = Objects.requireNonNull(mediaType);
        this.bytes = bytes.clone();
    }

    @Override
    public String getType() {
        return "image";
    }

    public String getMediaType() {
        return mediaType;
    }

    @JsonIgnore
    public String encodeBase64() {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
