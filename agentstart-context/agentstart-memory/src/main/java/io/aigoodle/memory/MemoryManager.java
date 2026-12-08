package io.aigoodle.memory;

import java.util.List;

/** High-level lifecycle and retrieval facade used by agent runtimes. */
public interface MemoryManager {
    MemoryItem remember(MemoryWrite write);

    List<MemoryItem> recall(MemoryQuery query);

    /** Chronological permanent conversation history, oldest first. */
    List<MemoryItem> history(String tenantId, String ownerId, String conversationId, int limit);

    /** Permanent audit transcript, independent of whether personal recall is enabled. */
    default void rememberTranscript(String tenantId, String ownerId, String conversationId,
            String userContent, String assistantContent, String sourceAppId) {
        var metadata = sourceAppId == null ? java.util.Map.<String, String>of() : java.util.Map.of("sourceAppId", sourceAppId);
        if (userContent != null && !userContent.isBlank()) remember(new MemoryWrite(tenantId, ownerId,
                conversationId, MemoryTier.CONVERSATION, MemoryRole.USER, userContent, .5, metadata));
        if (assistantContent != null && !assistantContent.isBlank()) remember(new MemoryWrite(tenantId, ownerId,
                conversationId, MemoryTier.CONVERSATION, MemoryRole.ASSISTANT, assistantContent, .5, metadata));
    }

    default void rememberExchange(
            String tenantId, String ownerId, String conversationId, String userContent, String assistantContent) {
        rememberExchange(tenantId, ownerId, conversationId, userContent, assistantContent, null);
    }

    default void rememberExchange(
            String tenantId,
            String ownerId,
            String conversationId,
            String userContent,
            String assistantContent,
            String sourceAppId) {
        rememberExchange(tenantId, ownerId, conversationId, userContent, assistantContent, sourceAppId, null);
    }

    default void rememberExchange(String tenantId, String ownerId, String conversationId, String userContent,
            String assistantContent, String sourceAppId, String runId) {
        var metadata = new java.util.HashMap<String, String>();
        if (runId != null) metadata.put("runId", runId);
        if (sourceAppId != null) metadata.put("sourceAppId", sourceAppId);
        for (MemoryTier tier : List.of(MemoryTier.CONVERSATION, MemoryTier.SHORT_TERM, MemoryTier.WORKING)) {
            if (userContent != null && !userContent.isBlank())
                remember(new MemoryWrite(
                        tenantId, ownerId, conversationId, tier, MemoryRole.USER, userContent, .5, metadata));
            if (assistantContent != null && !assistantContent.isBlank())
                remember(new MemoryWrite(
                        tenantId, ownerId, conversationId, tier, MemoryRole.ASSISTANT, assistantContent, .5, metadata));
        }
    }

    /** Recent personal context from other conversations/applications. */
    default List<MemoryItem> personalContext(
            String tenantId, String ownerId, String conversationId, String query, int limit) {
        if (ownerId == null || ownerId.isBlank())
            throw new IllegalArgumentException("Personal memory ownerId is required");
        return recall(new MemoryQuery(
                        tenantId,
                        ownerId,
                        null,
                        query,
                        java.util.Set.of(MemoryTier.SHORT_TERM, MemoryTier.LONG_TERM),
                        limit,
                        conversationId,
                        null))
                .stream()
                .filter(item -> item.tier() == MemoryTier.LONG_TERM
                        || !java.util.Objects.equals(conversationId, item.conversationId()))
                .toList();
    }

    default void forget(String tenantId, String ownerId, String memoryId) {
        throw new UnsupportedOperationException("Single-memory deletion is not supported");
    }

    /** Removes all personal memory and transcripts for one person in one tenant. */
    default void forgetPerson(String tenantId, String ownerId) {
        throw new UnsupportedOperationException("Personal memory deletion is not supported");
    }

    void forgetConversation(String tenantId, String ownerId, String conversationId);

    /** Tenant-scoped working-memory eviction for embedded multi-tenant hosts. */
    default void clearWorkingMemory(String tenantId, String ownerId, String conversationId) {
        clearWorkingMemory(conversationId);
    }

    /**
     * Compatibility-wide eviction by conversation id. New multi-tenant callers should use the
     * tenant-scoped overload to avoid clearing another tenant's same-named conversation.
     */
    void clearWorkingMemory(String conversationId);
}
