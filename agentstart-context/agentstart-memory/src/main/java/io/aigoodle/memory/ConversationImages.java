package io.aigoodle.memory;

import io.aigoodle.common.util.JsonUtils;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Finds stable image references in a conversation transcript, without retaining URLs. */
public final class ConversationImages {
    private ConversationImages() {}

    public static Optional<Map<String, Object>> latest(MemoryManager memory, String tenant, String owner,
            String conversation, MemoryRole role, int limit) {
        if (memory == null || conversation == null || conversation.isBlank() || owner == null || owner.isBlank())
            return Optional.empty();
        List<MemoryItem> history = memory.history(tenant, owner, conversation, Math.max(1, Math.min(limit, 100)));
        for (int i = history.size() - 1; i >= 0; i--) {
            MemoryItem item = history.get(i);
            if (role != null && item.role() != role) continue;
            if (item.role() == MemoryRole.ASSISTANT) {
                var compact = io.aigoodle.common.util.ArtifactMessages.compact(item.content());
                if (compact != null) {
                    var found = last(compact.get("files"));
                    if (found.isPresent()) return found;
                }
            } else if (item.role() == MemoryRole.USER) {
                for (String key : List.of("attachments", "data", "submission")) {
                    String json = item.metadata().get(key);
                    if (json == null) continue;
                    try {
                        Object parsed = JsonUtils.parse(json, Object.class);
                        if (parsed instanceof Map<?, ?> map) {
                            parsed = map.containsKey("attachments") ? map.get("attachments") : map.get("images");
                        }
                        var found = last(parsed);
                        if (found.isPresent()) return found;
                    } catch (RuntimeException ignored) {
                        // Historical metadata is optional and may predate structured submissions.
                    }
                }
            }
        }
        return Optional.empty();
    }

    public static Optional<Map<String, Object>> last(Object value) {
        if (!(value instanceof List<?> files)) return Optional.empty();
        for (int i = files.size() - 1; i >= 0; i--) {
            if (files.get(i) instanceof Map<?, ?> file && "image".equals(file.get("kind"))
                    && file.get("artifactId") instanceof String id
                    && id.matches("(?:[1-9][0-9]{0,18}|[a-f0-9]{64})")
                    && (file.get("status") == null || "READY".equals(file.get("status"))))
                return Optional.of(Map.of("artifactId", id, "kind", "image"));
        }
        return Optional.empty();
    }
}
