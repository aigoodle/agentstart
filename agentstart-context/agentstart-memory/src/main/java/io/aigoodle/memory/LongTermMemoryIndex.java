package io.aigoodle.memory;

import java.util.List;

/** Durable semantic index. Every search MUST filter tenant and personal owner before top-k. */
public interface LongTermMemoryIndex {
    void upsert(MemoryItem item);

    void delete(String tenantId, String ownerId, String memoryId);

    List<Match> search(MemoryQuery query);

    record Match(String id, double similarity) {}
}
