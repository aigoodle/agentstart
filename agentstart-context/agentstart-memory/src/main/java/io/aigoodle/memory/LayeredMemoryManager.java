package io.aigoodle.memory;

import io.aigoodle.memory.config.MemoryProperties;
import io.aigoodle.memory.extraction.MemoryExchange;
import io.aigoodle.memory.extraction.MemoryExtractor;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Bounded working memory plus persisted short/long-term memory with hybrid ranking. */
public class LayeredMemoryManager implements MemoryManager {
    private record WorkingKey(String tenantId, String ownerId, String conversationId) {
        private WorkingKey {
            tenantId = normalized(tenantId, "default");
            ownerId = normalized(ownerId, "anonymous");
            conversationId = normalized(conversationId, null);
            if (conversationId == null) throw new IllegalArgumentException("conversationId is required");
        }
    }

    private final MemoryStore store;
    private final MemoryProperties properties;
    private final Map<WorkingKey, Deque<MemoryItem>> working = new ConcurrentHashMap<>();
    private final List<MemoryExtractor> extractors;
    private final List<MemoryForgetListener> forgetListeners;

    public LayeredMemoryManager(MemoryStore store, MemoryProperties properties) {
        this(store, properties, List.of());
    }

    public LayeredMemoryManager(MemoryStore store, MemoryProperties properties, List<MemoryExtractor> extractors) {
        this(store, properties, extractors, List.of());
    }

    public LayeredMemoryManager(
            MemoryStore store,
            MemoryProperties properties,
            List<MemoryExtractor> extractors,
            List<MemoryForgetListener> forgetListeners) {
        this.forgetListeners = List.copyOf(forgetListeners);
        this.store = store;
        this.properties = properties;
        this.extractors = extractors == null ? List.of() : List.copyOf(extractors);
    }

    @Override
    public void rememberExchange(
            String tenantId, String ownerId, String conversationId, String userContent, String assistantContent) {
        rememberExchange(tenantId, ownerId, conversationId, userContent, assistantContent, null);
    }

    @Override
    public void rememberExchange(
            String tenantId,
            String ownerId,
            String conversationId,
            String userContent,
            String assistantContent,
            String sourceAppId) {
        rememberExchange(tenantId, ownerId, conversationId, userContent, assistantContent, sourceAppId, null);
    }

    @Override
    public void rememberExchange(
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

    @Override
    public void rememberExchangeWithMetadata(
            String tenantId,
            String ownerId,
            String conversationId,
            String userContent,
            String assistantContent,
            String sourceAppId,
            String runId,
            java.util.Map<String, String> userMetadata) {
        MemoryManager.super.rememberExchangeWithMetadata(
                tenantId, ownerId, conversationId, userContent, assistantContent, sourceAppId, runId, userMetadata);
        if (!properties.isExtractionEnabled() || extractors.isEmpty() || ownerId.startsWith("session:")) return;
        MemoryExchange exchange = new MemoryExchange(tenantId, ownerId, conversationId, userContent, assistantContent);
        for (MemoryExtractor extractor : extractors) {
            try {
                List<MemoryWrite> extracted = extractor.extract(exchange);
                if (extracted == null) continue;
                for (MemoryWrite write : extracted) {
                    if (write == null) continue;
                    var metadata = new HashMap<String, String>();
                    if (write.metadata() != null) metadata.putAll(write.metadata());
                    if (sourceAppId != null) metadata.put("sourceAppId", sourceAppId);
                    if (conversationId != null) metadata.put("sourceConversationId", conversationId);
                    // Extractors supply content, never authority over a different person's memory.
                    remember(new MemoryWrite(
                            tenantId,
                            ownerId,
                            null,
                            MemoryTier.LONG_TERM,
                            MemoryRole.FACT,
                            write.content(),
                            write.importance(),
                            metadata));
                }
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(LayeredMemoryManager.class)
                        .warn("Personal memory extraction failed", failure);
            }
        }
    }

    @Override
    public MemoryItem remember(MemoryWrite write) {
        Objects.requireNonNull(write, "write");
        if (write.content() == null || write.content().isBlank()) {
            throw new IllegalArgumentException("Memory content must not be blank");
        }
        MemoryTier tier = write.tier() == null ? MemoryTier.SHORT_TERM : write.tier();
        if (tier == MemoryTier.SHORT_TERM && write.importance() >= properties.getLongTermThreshold()) {
            tier = MemoryTier.LONG_TERM;
        }
        if (write.ownerId() == null || write.ownerId().isBlank())
            throw new IllegalArgumentException("Personal memory ownerId is required");
        Instant now = Instant.now();
        Instant expiresAt = tier == MemoryTier.SHORT_TERM
                ? now.plus(properties.getShortTermTtl())
                : tier == MemoryTier.WORKING ? now.plus(properties.getWorkingTtl()) : null;
        var metadata = new HashMap<String, String>();
        if (write.metadata() != null) metadata.putAll(write.metadata());
        if (tier == MemoryTier.LONG_TERM && !metadata.containsKey("factKey"))
            metadata.put(
                    "factKey",
                    "content:"
                            + UUID.nameUUIDFromBytes(
                                    normalize(write.content()).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        MemoryItem previous = tier == MemoryTier.LONG_TERM
                ? store.fact(
                                write.tenantId() == null ? "default" : write.tenantId(),
                                write.ownerId(),
                                metadata.get("factKey"))
                        .orElse(null)
                : null;
        MemoryItem item = new MemoryItem(
                previous == null ? com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr() : previous.id(),
                write.tenantId(),
                write.ownerId(),
                write.conversationId(),
                tier,
                write.role(),
                write.content(),
                write.importance(),
                previous == null ? now : previous.createdAt(),
                expiresAt,
                previous == null ? 0 : previous.accessCount(),
                metadata,
                now,
                previous == null ? null : previous.lastAccessedAt());
        if (tier == MemoryTier.WORKING) {
            rememberWorking(item);
        } else {
            store.save(item);
        }
        return item;
    }

    @Override
    public List<MemoryItem> recall(MemoryQuery query) {
        Objects.requireNonNull(query, "query");
        if ((query.ownerId() == null || query.ownerId().isBlank())
                && !(query.sourceAppId() != null && query.tiers().equals(Set.of(MemoryTier.CONVERSATION))))
            throw new IllegalArgumentException("Personal memory ownerId is required");
        Instant now = Instant.now();
        List<MemoryItem> candidates = new ArrayList<>();
        if (query.tiers().contains(MemoryTier.WORKING) && query.conversationId() != null) {
            Deque<MemoryItem> window =
                    working.get(workingKey(query.tenantId(), query.ownerId(), query.conversationId()));
            if (window != null) {
                synchronized (window) {
                    candidates.addAll(window);
                }
            }
        }
        Set<MemoryTier> persistedTiers = new HashSet<>(query.tiers());
        persistedTiers.remove(MemoryTier.WORKING);
        if (!persistedTiers.isEmpty()) {
            candidates.addAll(store.find(new MemoryQuery(
                    query.tenantId(),
                    query.ownerId(),
                    query.conversationId(),
                    query.query(),
                    persistedTiers,
                    query.limit(),
                    query.excludeConversationId(),
                    query.sourceAppId())));
        }
        // A pure working-memory read without a search query is prompt context,
        // not retrieval: preserve complete turn order even when multiple writes
        // receive the same clock timestamp.
        if ((query.query() == null || query.query().isBlank()) && query.tiers().equals(Set.of(MemoryTier.WORKING))) {
            var active = candidates.stream().filter(item -> !item.expired(now)).toList();
            return active.stream()
                    .skip(Math.max(0, active.size() - query.limit()))
                    .toList();
        }
        if ((query.query() == null || query.query().isBlank())
                && query.tiers().equals(Set.of(MemoryTier.CONVERSATION))) {
            // Store returns newest first, using sequence_no to break timestamp ties.
            // Transcript reads must never be ranked by recall relevance or access count.
            List<MemoryItem> recent = new ArrayList<>(candidates.stream()
                    .filter(item -> !item.expired(now))
                    .limit(query.limit())
                    .toList());
            Collections.reverse(recent);
            return recent;
        }
        boolean hasRelevant = query.query() != null
                && !query.query().isBlank()
                && candidates.stream().anyMatch(item -> !item.expired(now) && relevance(item, query.query()) > 0);
        List<MemoryItem> result = candidates.stream()
                .filter(item -> !hasRelevant || relevance(item, query.query()) > 0)
                .filter(item -> !item.expired(now))
                .sorted(Comparator.comparingDouble((MemoryItem item) -> score(item, query.query(), now))
                        .reversed()
                        .thenComparing(MemoryItem::createdAt, Comparator.reverseOrder()))
                .limit(query.limit())
                .toList();
        store.recordAccess(
                query.tenantId(),
                result.stream()
                        .filter(item -> item.tier() != MemoryTier.WORKING)
                        .map(MemoryItem::id)
                        .filter(Objects::nonNull)
                        .toList(),
                now);
        return result;
    }

    @Override
    public List<MemoryItem> history(String tenantId, String ownerId, String conversationId, int limit) {
        if (conversationId == null || conversationId.isBlank()) return List.of();
        if (ownerId == null || ownerId.isBlank())
            throw new IllegalArgumentException("Personal memory ownerId is required");
        List<MemoryItem> recentFirst = store.find(new MemoryQuery(
                tenantId, ownerId, conversationId, null, Set.of(MemoryTier.CONVERSATION), Math.max(1, limit)));
        if (recentFirst.isEmpty())
            recentFirst = store.find(new MemoryQuery(
                    tenantId, ownerId, conversationId, null, Set.of(MemoryTier.SHORT_TERM), Math.max(1, limit)));
        recentFirst = new ArrayList<>(recentFirst);
        Collections.reverse(recentFirst);
        return recentFirst.stream()
                .filter(item -> !item.expired(Instant.now()))
                .sorted(Comparator.comparing(MemoryItem::createdAt))
                .skip(Math.max(0, recentFirst.size() - Math.max(1, limit)))
                .toList();
    }

    @Override
    public void clearWorkingMemory(String conversationId) {
        if (conversationId == null || conversationId.isBlank()) return;
        String selected = conversationId.trim();
        working.keySet().removeIf(key -> selected.equals(key.conversationId()));
    }

    @Override
    public void clearWorkingMemory(String tenantId, String ownerId, String conversationId) {
        if (conversationId != null && !conversationId.isBlank()) {
            working.remove(workingKey(tenantId, ownerId, conversationId));
        }
    }

    @Override
    public void forgetConversation(String tenantId, String ownerId, String conversationId) {
        requireOwner(ownerId);
        clearWorkingMemory(tenantId, ownerId, conversationId);
        if (conversationId != null && !conversationId.isBlank()) {
            String tenant = normalized(tenantId, "default");
            store.delete(tenant, ownerId, conversationId);
            forgetListeners.forEach(listener -> listener.conversationForgotten(tenant, ownerId, conversationId));
        }
    }

    @Override
    public void forget(String tenantId, String ownerId, String memoryId) {
        requireOwner(ownerId);
        store.deleteItem(normalized(tenantId, "default"), ownerId, memoryId);
        // Runtime state may contain an earlier copy of a forgotten fact in its prompt.
        forgetListeners.forEach(listener -> listener.personForgotten(normalized(tenantId, "default"), ownerId));
    }

    @Override
    public void forgetPerson(String tenantId, String ownerId) {
        requireOwner(ownerId);
        store.deletePerson(normalized(tenantId, "default"), ownerId);
        forgetListeners.forEach(listener -> listener.personForgotten(normalized(tenantId, "default"), ownerId));
        working.keySet()
                .removeIf(key -> key.tenantId().equals(normalized(tenantId, "default"))
                        && key.ownerId().equals(ownerId));
    }

    /** Evict inactive conversations as well as expired messages. */
    public void purgeWorkingMemory() {
        Instant now = Instant.now();
        working.keySet()
                .forEach(key -> working.computeIfPresent(key, (ignored, window) -> {
                    synchronized (window) {
                        window.removeIf(item -> item.expired(now));
                        return window.isEmpty() ? null : window;
                    }
                }));
    }

    private void rememberWorking(MemoryItem item) {
        if (item.conversationId() == null || item.conversationId().isBlank()) return;
        working.compute(workingKey(item.tenantId(), item.ownerId(), item.conversationId()), (key, existing) -> {
            Deque<MemoryItem> window = existing == null ? new ArrayDeque<>() : existing;
            synchronized (window) {
                window.addLast(item);
                while (window.size() > Math.max(1, properties.getWorkingCapacity())) window.removeFirst();
            }
            return window;
        });
    }

    private double score(MemoryItem item, String query, Instant now) {
        double ageHours = Math.max(0, Duration.between(item.updatedAt(), now).toMinutes() / 60.0);
        double recency = Math.exp(-ageHours / (item.tier() == MemoryTier.LONG_TERM ? 720.0 : 72.0));
        return properties.getRecencyWeight() * recency
                + properties.getRelevanceWeight()
                        * Math.max(
                                lexicalRelevance(item.content(), query),
                                Double.parseDouble(item.metadata().getOrDefault("_semanticScore", "0")))
                + properties.getImportanceWeight() * item.importance()
                + properties.getAccessWeight()
                        * Math.min(1.0, Math.log1p(Math.max(0, item.accessCount())) / Math.log(11));
    }

    private static double relevance(MemoryItem item, String query) {
        return Math.max(
                lexicalRelevance(item.content(), query),
                Double.parseDouble(item.metadata().getOrDefault("_semanticScore", "0")));
    }

    static double lexicalRelevance(String content, String query) {
        if (query == null || query.isBlank()) return 0;
        Set<String> terms = io.aigoodle.memory.store.JdbcMemoryStore.searchTerms(query);
        String normalized = content.toLowerCase(Locale.ROOT);
        long matches = terms.stream().filter(normalized::contains).count();
        return (double) matches / terms.size();
    }

    private static String normalize(String content) {
        return content == null ? "" : content.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static WorkingKey workingKey(String tenantId, String ownerId, String conversationId) {
        return new WorkingKey(tenantId, ownerId, conversationId);
    }

    private static void requireOwner(String ownerId) {
        if (ownerId == null || ownerId.isBlank())
            throw new IllegalArgumentException("Personal memory ownerId is required");
    }

    private static String normalized(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
