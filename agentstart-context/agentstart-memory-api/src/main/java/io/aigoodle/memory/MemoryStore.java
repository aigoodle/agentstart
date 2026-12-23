package io.aigoodle.memory;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Persistence SPI; applications may replace JDBC with a vector or remote store. */
public interface MemoryStore {
    void save(MemoryItem item);

    List<MemoryItem> find(MemoryQuery query);

    default void delete(String tenantId, String ownerId, String conversationId) {}

    default java.util.Optional<MemoryItem> fact(String tenantId, String ownerId, String factKey) {
        return java.util.Optional.empty();
    }

    default void deleteItem(String tenantId, String ownerId, String id) {
        throw new UnsupportedOperationException("Single-memory deletion is not supported");
    }

    default void deletePerson(String tenantId, String ownerId) {
        throw new UnsupportedOperationException("Personal memory deletion is not supported");
    }

    /** Retry durable vector index work; implementations must retain failed tasks. */
    default void synchronizeIndex(int limit) {}

    default void purgeExpired(Instant now) {}
    /** Records successful recall so stores can reinforce frequently useful memories. */
    default void recordAccess(String tenantId, Collection<String> memoryIds, Instant accessedAt) {
        recordAccess(memoryIds, accessedAt);
    }
    /** @deprecated Implement the tenant-aware overload. */
    @Deprecated(forRemoval = false)
    default void recordAccess(Collection<String> memoryIds, Instant accessedAt) {}
}
