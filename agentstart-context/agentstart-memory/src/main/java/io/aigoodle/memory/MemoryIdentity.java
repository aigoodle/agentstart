package io.aigoodle.memory;

import io.aigoodle.common.context.UserContextHolder;

/** Resolve personal ownership only from the host-authenticated identity. */
public final class MemoryIdentity {
    private MemoryIdentity() {}

    public static String owner(String conversationId) {
        var principal = UserContextHolder.get();
        Object trustedOwner = principal == null ? null : principal.attr("personalMemoryOwnerId");
        String user =
                trustedOwner instanceof String value && !value.isBlank() ? value : UserContextHolder.currentUserId();
        if (user != null && !user.isBlank()) return user.trim();
        if (conversationId == null || conversationId.isBlank())
            throw new IllegalArgumentException("A user or conversation identity is required for memory");
        // Unknown callers never share personal memory across sessions or applications.
        return sessionOwner(conversationId);
    }

    public static String sessionOwner(String conversationId) {
        if (conversationId == null || conversationId.isBlank())
            throw new IllegalArgumentException("conversationId is required");
        return "session:"
                + java.util.UUID.nameUUIDFromBytes(conversationId.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
