package io.aigoodle.memory.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.memory.*;
import io.aigoodle.memory.entity.MemoryEntity;
import io.aigoodle.memory.mapper.MemoryMapper;
import io.aigoodle.persistence.TenantSqlScope;
import java.time.*;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

/** SQL audit source plus a retryable, transactionally marked long-term vector index. */
public class JdbcMemoryStore implements MemoryStore {
    private static final Logger log = LoggerFactory.getLogger(JdbcMemoryStore.class);
    private final MemoryMapper mapper;
    private final LongTermMemoryIndex index;

    public JdbcMemoryStore(MemoryMapper mapper) {
        this(mapper, null);
    }

    public JdbcMemoryStore(MemoryMapper mapper, LongTermMemoryIndex index) {
        this.mapper = mapper;
        this.index = index;
    }

    @Override
    @Transactional
    public void save(MemoryItem item) {
        MemoryEntity entity = new MemoryEntity();
        entity.setId(item.id());
        entity.setTenantId(item.tenantId());
        entity.setOwnerId(item.ownerId());
        entity.setConversationId(item.conversationId());
        entity.setTier(item.tier().name());
        entity.setRole(item.role().name());
        entity.setContent(item.content());
        entity.setImportance(item.importance());
        entity.setCreatedAt(toLocal(item.createdAt()));
        entity.setUpdatedAt(toLocal(item.updatedAt()));
        entity.setExpiresAt(toLocal(item.expiresAt()));
        entity.setLastAccessedAt(toLocal(item.lastAccessedAt()));
        entity.setAccessCount(item.accessCount());
        entity.setMetadataJson(JsonUtils.toJson(item.metadata()));
        entity.setFactKey(item.metadata().get("factKey"));
        entity.setSourceAppId(item.metadata().get("sourceAppId"));
        entity.setSourceConversationId(item.metadata().get("sourceConversationId"));
        entity.setDeleted(false);
        entity.setIndexPending(item.tier() == MemoryTier.LONG_TERM);
        var existing = mapper.selectOne(scope(item.tenantId(), item.ownerId()).eq(MemoryEntity::getId, item.id()));
        if (existing == null) mapper.insert(entity);
        else
            mapper.update(
                    entity,
                    new LambdaUpdateWrapper<MemoryEntity>()
                            .eq(MemoryEntity::getTenantId, item.tenantId())
                            .eq(MemoryEntity::getOwnerId, item.ownerId())
                            .eq(MemoryEntity::getId, item.id()));
    }

    @Override
    public Optional<MemoryItem> fact(String tenantId, String ownerId, String factKey) {
        return Optional.ofNullable(mapper.selectOne(scope(tenantId, ownerId)
                        .eq(MemoryEntity::getDeleted, false)
                        .eq(MemoryEntity::getFactKey, factKey)))
                .map(JdbcMemoryStore::toItem);
    }

    @Override
    public List<MemoryItem> find(MemoryQuery query) {
        Map<String, Double> similarities = new HashMap<>();
        boolean searching = query.query() != null && !query.query().isBlank();
        if (index != null && searching && query.tiers().contains(MemoryTier.LONG_TERM)) {
            try {
                for (var match : index.search(query)) similarities.put(match.id(), match.similarity());
            } catch (RuntimeException failure) {
                log.warn("Personal memory vector search failed; using SQL retrieval", failure);
            }
        }
        int candidates = (int) Math.min(1000L, (long) query.limit() * 8);
        var wrapper = scope(query.tenantId(), query.ownerId())
                .eq(MemoryEntity::getDeleted, false)
                .in(
                        MemoryEntity::getTier,
                        query.tiers().stream().map(Enum::name).toList())
                .eq(
                        query.conversationId() != null
                                && !query.conversationId().isBlank(),
                        MemoryEntity::getConversationId,
                        query.conversationId())
                .and(part -> part.isNull(MemoryEntity::getExpiresAt)
                        .or()
                        .gt(MemoryEntity::getExpiresAt, toLocal(Instant.now())));
        if (query.excludeConversationId() != null)
            wrapper.and(part -> part.eq(MemoryEntity::getTier, MemoryTier.LONG_TERM.name())
                    .or()
                    .isNull(MemoryEntity::getConversationId)
                    .or()
                    .ne(MemoryEntity::getConversationId, query.excludeConversationId()));
        if (query.sourceAppId() != null) wrapper.eq(MemoryEntity::getSourceAppId, query.sourceAppId());
        var found = new LinkedHashMap<String, MemoryItem>();
        // SQL prefilter scans the whole personal scope, so old matches are not hidden by recent turns.
        if (searching) {
            var lexical = wrapper.clone();
            var terms = searchTerms(query.query());
            lexical.and(part -> {
                for (String term : terms) part.or().apply("LOWER(content) LIKE {0}", "%" + escapeLike(term) + "%");
            });
            lexical.orderByDesc(MemoryEntity::getUpdatedAt)
                    .orderByDesc(MemoryEntity::getSequenceNo)
                    .last("limit " + candidates);
            mapper.selectList(lexical).forEach(row -> found.put(row.getId(), toItem(row)));
        }
        // Keep vector hits even when there is no literal word overlap.
        if (!similarities.isEmpty()) {
            var semantic = wrapper.clone().in(MemoryEntity::getId, similarities.keySet());
            mapper.selectList(semantic).forEach(row -> {
                MemoryItem item = toItem(row);
                var metadata = new HashMap<>(item.metadata());
                metadata.put("_semanticScore", Double.toString(similarities.get(row.getId())));
                found.put(
                        row.getId(),
                        new MemoryItem(
                                item.id(),
                                item.tenantId(),
                                item.ownerId(),
                                item.conversationId(),
                                item.tier(),
                                item.role(),
                                item.content(),
                                item.importance(),
                                item.createdAt(),
                                item.expiresAt(),
                                item.accessCount(),
                                metadata,
                                item.updatedAt(),
                                item.lastAccessedAt()));
            });
        }
        // Recent fallback also covers records awaiting first embedding/re-indexing.
        wrapper.orderByDesc(MemoryEntity::getCreatedAt)
                .orderByDesc(MemoryEntity::getSequenceNo)
                .last("limit " + candidates);
        mapper.selectList(wrapper).forEach(row -> found.putIfAbsent(row.getId(), toItem(row)));
        return List.copyOf(found.values());
    }

    public static Set<String> searchTerms(String query) {
        Set<String> terms = new LinkedHashSet<>();
        for (String word : query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (word.isBlank()) continue;
            terms.add(word);
            if (word.matches(".*[\\p{IsHan}].*"))
                for (int i = 0; i < word.length() - 1 && terms.size() < 32; i++) terms.add(word.substring(i, i + 2));
            if (terms.size() >= 32) break;
        }
        if (terms.isEmpty()) terms.add(query.toLowerCase(Locale.ROOT));
        return terms;
    }

    private static String escapeLike(String term) {
        return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public void purgeExpired(Instant now) {
        TenantSqlScope.bypass(() ->
                mapper.delete(new LambdaQueryWrapper<MemoryEntity>().le(MemoryEntity::getExpiresAt, toLocal(now))));
    }

    @Override
    @Transactional
    public void delete(String tenantId, String ownerId, String conversationId) {
        markDeleted(tenantId, ownerId, new LambdaUpdateWrapper<MemoryEntity>().and(part -> part.eq(
                        MemoryEntity::getConversationId, conversationId)
                .or()
                .eq(MemoryEntity::getSourceConversationId, conversationId)));
    }

    @Override
    @Transactional
    public void deleteItem(String tenantId, String ownerId, String id) {
        markDeleted(tenantId, ownerId, new LambdaUpdateWrapper<MemoryEntity>().eq(MemoryEntity::getId, id));
    }

    @Override
    @Transactional
    public void deletePerson(String tenantId, String ownerId) {
        if (ownerId == null || ownerId.isBlank()) throw new IllegalArgumentException("ownerId is required");
        markDeleted(tenantId, ownerId, new LambdaUpdateWrapper<>());
    }

    private void markDeleted(String tenantId, String ownerId, LambdaUpdateWrapper<MemoryEntity> wrapper) {
        mapper.update(
                null,
                wrapper.eq(MemoryEntity::getTenantId, tenantId)
                        .eq(ownerId != null && !ownerId.isBlank(), MemoryEntity::getOwnerId, ownerId)
                        .set(MemoryEntity::getDeleted, true)
                        .set(MemoryEntity::getIndexPending, true)
                        .set(MemoryEntity::getFactKey, null)
                        .set(MemoryEntity::getUpdatedAt, toLocal(Instant.now())));
    }

    @Override
    @Transactional
    public void synchronizeIndex(int limit) {
        // Row locks serialize indexing with updates/deletes, including workers on other processes.
        var tasks = TenantSqlScope.bypass(() -> mapper.selectList(new LambdaQueryWrapper<MemoryEntity>()
                .eq(MemoryEntity::getIndexPending, true)
                .orderByAsc(MemoryEntity::getUpdatedAt)
                .last("limit " + Math.max(1, Math.min(1000, limit)) + " FOR UPDATE SKIP LOCKED")));
        for (var task : tasks) {
            try {
                if (index != null && MemoryTier.LONG_TERM.name().equals(task.getTier())) {
                    if (Boolean.TRUE.equals(task.getDeleted()))
                        index.delete(task.getTenantId(), task.getOwnerId(), task.getId());
                    else index.upsert(toItem(task));
                } else if (index == null
                        && MemoryTier.LONG_TERM.name().equals(task.getTier())
                        && !Boolean.TRUE.equals(task.getDeleted())) continue;
                TenantSqlScope.bypass(() -> {
                    if (Boolean.TRUE.equals(task.getDeleted()))
                        mapper.delete(new LambdaQueryWrapper<MemoryEntity>()
                                .eq(MemoryEntity::getTenantId, task.getTenantId())
                                .eq(MemoryEntity::getId, task.getId()));
                    else
                        mapper.update(
                                null,
                                new LambdaUpdateWrapper<MemoryEntity>()
                                        .eq(MemoryEntity::getTenantId, task.getTenantId())
                                        .eq(MemoryEntity::getId, task.getId())
                                        .set(MemoryEntity::getIndexPending, false));
                });
            } catch (RuntimeException failure) {
                log.warn("Memory index synchronization will retry: {}", task.getId(), failure);
            }
        }
    }

    @Override
    public void recordAccess(String tenantId, Collection<String> ids, Instant at) {
        if (ids == null || ids.isEmpty()) return;
        mapper.update(
                null,
                new LambdaUpdateWrapper<MemoryEntity>()
                        .eq(MemoryEntity::getTenantId, tenantId)
                        .in(MemoryEntity::getId, ids)
                        .setSql("access_count = COALESCE(access_count, 0) + 1")
                        .set(MemoryEntity::getLastAccessedAt, toLocal(at)));
    }

    private static LambdaQueryWrapper<MemoryEntity> scope(String tenant, String owner) {
        return new LambdaQueryWrapper<MemoryEntity>()
                .eq(MemoryEntity::getTenantId, tenant)
                .eq(owner != null && !owner.isBlank(), MemoryEntity::getOwnerId, owner);
    }

    private static MemoryItem toItem(MemoryEntity value) {
        Map<String, String> metadata = value.getMetadataJson() == null
                ? Map.of()
                : JsonUtils.parse(value.getMetadataJson(), new TypeReference<Map<String, String>>() {});
        metadata = new HashMap<>(metadata);
        if (value.getSourceAppId() != null) metadata.put("sourceAppId", value.getSourceAppId());
        if (value.getSourceConversationId() != null)
            metadata.put("sourceConversationId", value.getSourceConversationId());
        return new MemoryItem(
                value.getId(),
                value.getTenantId(),
                value.getOwnerId(),
                value.getConversationId(),
                MemoryTier.valueOf(value.getTier()),
                MemoryRole.valueOf(value.getRole()),
                value.getContent(),
                value.getImportance() == null ? .5 : value.getImportance(),
                toInstant(value.getCreatedAt()),
                toInstant(value.getExpiresAt()),
                value.getAccessCount() == null ? 0 : value.getAccessCount(),
                metadata,
                toInstant(value.getUpdatedAt()),
                toInstant(value.getLastAccessedAt()));
    }

    private static LocalDateTime toLocal(Instant value) {
        return value == null ? null : LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
