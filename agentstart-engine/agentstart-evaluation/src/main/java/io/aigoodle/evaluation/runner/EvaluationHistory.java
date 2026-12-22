package io.aigoodle.evaluation.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.memory.MemoryItem;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.memory.MemoryQuery;
import io.aigoodle.memory.MemoryRole;
import io.aigoodle.memory.MemoryTier;
import io.aigoodle.memory.MemoryWrite;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A read-only transcript scoped to a single test item. No personal or workspace memory. */
final class EvaluationHistory implements MemoryManager {
    private final List<MemoryItem> history = new ArrayList<>();

    EvaluationHistory(String tenant, String conversation, JsonNode messages) {
        for (var message : messages) {
            MemoryRole role = "user".equals(message.path("role").asText()) ? MemoryRole.USER : MemoryRole.ASSISTANT;
            history.add(new MemoryItem(
                    "eval-" + history.size(),
                    tenant,
                    null,
                    conversation,
                    MemoryTier.CONVERSATION,
                    role,
                    message.path("content").asText(),
                    0,
                    Instant.EPOCH,
                    null,
                    0,
                    Map.of()));
        }
    }

    @Override
    public List<MemoryItem> history(String tenant, String owner, String conversation, int limit) {
        return List.copyOf(history.subList(Math.max(0, history.size() - Math.max(0, limit)), history.size()));
    }

    @Override
    public List<MemoryItem> recall(MemoryQuery query) {
        return List.of();
    }

    @Override
    public MemoryItem remember(MemoryWrite write) {
        throw new UnsupportedOperationException("评测上下文只读");
    }

    @Override
    public void forgetConversation(String tenantId, String ownerId, String conversationId) {}

    @Override
    public void clearWorkingMemory(String conversationId) {}
}
