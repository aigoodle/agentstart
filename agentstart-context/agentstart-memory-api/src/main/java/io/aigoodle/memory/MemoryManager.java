package io.aigoodle.memory;

import java.util.List;

/** High-level lifecycle and retrieval facade used by agent runtimes. */
public interface MemoryManager {
    MemoryItem remember(MemoryWrite write);

    List<MemoryItem> recall(MemoryQuery query);

    /** Chronological permanent conversation history, oldest first. */
    List<MemoryItem> history(String tenantId, String ownerId, String conversationId, int limit);

    /** Permanent audit transcript, independent of whether personal recall is enabled. */
    default void rememberTranscript(
            String tenantId,
            String ownerId,
            String conversationId,
            String userContent,
            String assistantContent,
            String sourceAppId) {
        rememberTranscriptWithMetadata(
                tenantId, ownerId, conversationId, userContent, assistantContent, sourceAppId, java.util.Map.of());
    }

    /** UI submission details are audit metadata, never part of the model's conversation text. */
    default void rememberTranscriptWithMetadata(
            String tenantId,
            String ownerId,
            String conversationId,
            String userContent,
            String assistantContent,
            String sourceAppId,
            java.util.Map<String, String> userMetadata) {
        var metadata = new java.util.HashMap<String, String>();
        if (sourceAppId != null) metadata.put("sourceAppId", sourceAppId);
        var user = new java.util.HashMap<>(metadata);
        user.putAll(userMetadata);
        if ((userContent != null && !userContent.isBlank()) || !userMetadata.isEmpty())
            remember(new MemoryWrite(
                    tenantId,
                    ownerId,
                    conversationId,
                    MemoryTier.CONVERSATION,
                    MemoryRole.USER,
                    userContent == null || userContent.isBlank() ? "[用户提交了附件]" : userContent,
                    .5,
                    user));
        if (assistantContent != null && !assistantContent.isBlank())
            remember(new MemoryWrite(
                    tenantId,
                    ownerId,
                    conversationId,
                    MemoryTier.CONVERSATION,
                    MemoryRole.ASSISTANT,
                    assistantContent,
                    .5,
                    metadata));
    }

    /** Only a bounded display snapshot is accepted from request variables. */
    static java.util.Map<String, String> submissionMetadata(java.util.Map<String, Object> variables) {
        if (variables == null) return java.util.Map.of();
        if (variables.get("businessId") instanceof String
                && variables.get("parameters") instanceof java.util.Map<?, ?>) {
            var data = new java.util.LinkedHashMap<String, Object>();
            for (String key : java.util.List.of(
                    "version",
                    "businessId",
                    "entry",
                    "configRevision",
                    "parameters",
                    "skills",
                    "tools",
                    "attachments",
                    "display")) {
                if (variables.containsKey(key)) data.put(key, variables.get(key));
            }
            try {
                String json = io.aigoodle.common.util.JsonUtils.toJson(data);
                return json.length() <= 100000 ? java.util.Map.of("data", json) : java.util.Map.of();
            } catch (RuntimeException invalidJson) {
                return java.util.Map.of();
            }
        }
        Object raw = variables.get("_chat_submission");
        var result = new java.util.HashMap<String, String>();
        if (raw instanceof String value && value.length() <= 32000) result.put("submission", value);
        if (variables.get("attachments") instanceof java.util.List<?> attachments) {
            var ids = attachments.stream()
                    .filter(item -> item instanceof java.util.Map<?, ?>)
                    .map(item -> (java.util.Map<?, ?>) item)
                    .filter(item -> "image".equals(item.get("kind")))
                    .map(item -> item.get("artifactId"))
                    .filter(id -> id instanceof String && ((String) id).matches("(?:[1-9][0-9]{0,18}|[a-f0-9]{64})"))
                    .limit(14)
                    .map(id -> java.util.Map.of("artifactId", id, "kind", "image"))
                    .toList();
            if (!ids.isEmpty()) result.put("attachments", io.aigoodle.common.util.JsonUtils.toJson(ids));
        }
        return java.util.Map.copyOf(result);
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

    default void rememberExchange(
            String tenantId,
            String ownerId,
            String conversationId,
            String userContent,
            String assistantContent,
            String sourceAppId,
            String runId) {
        rememberExchangeWithMetadata(
                tenantId,
                ownerId,
                conversationId,
                userContent,
                assistantContent,
                sourceAppId,
                runId,
                java.util.Map.of());
    }

    default void rememberExchangeWithMetadata(
            String tenantId,
            String ownerId,
            String conversationId,
            String userContent,
            String assistantContent,
            String sourceAppId,
            String runId,
            java.util.Map<String, String> userMetadata) {
        var metadata = new java.util.HashMap<String, String>();
        if (runId != null) metadata.put("runId", runId);
        if (sourceAppId != null) metadata.put("sourceAppId", sourceAppId);
        var user = new java.util.HashMap<>(metadata);
        user.putAll(userMetadata);
        for (MemoryTier tier : List.of(MemoryTier.CONVERSATION, MemoryTier.SHORT_TERM, MemoryTier.WORKING)) {
            if ((userContent != null && !userContent.isBlank()) || !userMetadata.isEmpty())
                remember(new MemoryWrite(
                        tenantId,
                        ownerId,
                        conversationId,
                        tier,
                        MemoryRole.USER,
                        userContent == null || userContent.isBlank() ? "[用户提交了附件]" : userContent,
                        .5,
                        user));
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
