package io.aigoodle.memory;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Read-only inventory. Inspection must never reinforce recall or invoke a model. */
public interface MemoryInspector {
    enum View {
        ALL,
        SHORT_TERM,
        LONG_TERM,
        CONVERSATION,
        REVIEW
    }

    record Owner(String ownerId, long conversations, Instant updatedAt) {}

    record Owners(List<Owner> records, long total) {}

    record Query(
            String ownerId, View view, String keyword, String conversationId, String appId, int page, int pageSize) {}

    record Entry(
            String id,
            String tier,
            String role,
            String content,
            String appId,
            String conversationId,
            String factKey,
            Double importance,
            Integer accessCount,
            Instant lastAccessedAt,
            Instant createdAt,
            Instant updatedAt,
            Instant expiresAt,
            String notebook,
            String issue) {}

    record Result(List<Entry> records, long total, Map<View, Long> counts, boolean workspaceIncomplete) {}

    Owners owners(String keyword, int page, int pageSize);

    Result search(Query query);
}
