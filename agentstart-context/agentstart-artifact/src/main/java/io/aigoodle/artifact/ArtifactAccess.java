package io.aigoodle.artifact;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Short-lived file capability; every signed link is minted after owner authorization. */
public final class ArtifactAccess {
    public record Grant(String tenant, String owner, String id, boolean download) {}

    private final byte[] secret;

    public ArtifactAccess(String configured) {
        secret = configured == null || configured.isBlank() ? random() : configured.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] random() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    public String issue(String tenant, String owner, String id, boolean download) {
        String payload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString((tenant + "\n" + owner + "\n" + id + "\n" + download + "\n"
                                + (System.currentTimeMillis() + 300000))
                        .getBytes(StandardCharsets.UTF_8));
        return payload + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(payload));
    }

    public Grant verify(String id, String ticket) {
        try {
            String[] parts = ticket.split("\\.", -1);
            if (parts.length != 2
                    || ticket.length() > 2048
                    || !MessageDigest.isEqual(
                            sign(parts[0]), Base64.getUrlDecoder().decode(parts[1])))
                throw new IllegalArgumentException();
            String[] claims =
                    new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8).split("\n", -1);
            if (claims.length != 5 || !id.equals(claims[2]) || Long.parseLong(claims[4]) < System.currentTimeMillis())
                throw new IllegalArgumentException();
            return new Grant(claims[0], claims[1], id, Boolean.parseBoolean(claims[3]));
        } catch (Exception invalid) {
            throw new IllegalArgumentException("Invalid or expired artifact access ticket");
        }
    }

    private byte[] sign(String payload) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
