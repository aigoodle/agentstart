package io.aigoodle.memory;

import java.time.Instant;
import java.util.List;

/** Optional read-only view of agent-managed notebooks. Each document counts once, not once per line. */
public interface WorkspaceMemoryReader {
    record Document(String appId, String name, String content, Instant updatedAt) {}

    record Snapshot(List<Document> documents, boolean incomplete) {}

    Snapshot read(String tenantId, String ownerId, List<String> appIds);
}
