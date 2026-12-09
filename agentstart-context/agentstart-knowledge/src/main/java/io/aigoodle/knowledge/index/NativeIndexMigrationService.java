package io.aigoodle.knowledge.index;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.entity.*;
import io.aigoodle.knowledge.mapper.*;
import io.aigoodle.knowledge.service.DatasetService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Explicit, bounded migration of the current index; business segments and old external indexes are retained. */
public final class NativeIndexMigrationService {
    private final DatasetService datasets;
    private final DatasetMapper datasetMapper;
    private final IndexVersionMapper versions;
    private final SegmentMapper segments;
    private final VectorStoreManager stores;
    private final org.springframework.transaction.support.TransactionTemplate transaction;
    private final SegmentIndexDocumentMapper documents = new SegmentIndexDocumentMapper();

    public NativeIndexMigrationService(
            DatasetService datasets,
            DatasetMapper datasetMapper,
            IndexVersionMapper versions,
            SegmentMapper segments,
            VectorStoreManager stores,
            org.springframework.transaction.PlatformTransactionManager transactions) {
        this.datasets = datasets;
        this.datasetMapper = datasetMapper;
        this.versions = versions;
        this.segments = segments;
        this.stores = stores;
        this.transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
    }

    public record Result(
            String datasetId, int reembeddedSegments, boolean reusedExistingVectors, boolean alreadyNative) {}

    public Result migrate(String tenant, String datasetId) {
        var dataset = datasets.require(tenant, datasetId);
        if ("AGENTSCOPE".equals(dataset.getVectorEngine())) return new Result(datasetId, 0, false, true);
        if (!stores.hasVectorIndex(dataset))
            throw new IllegalArgumentException("Configure an embedding model before migrating the vector index");
        String token = UUID.randomUUID().toString();
        var now = java.time.LocalDateTime.now();
        int acquired = datasetMapper.update(
                null,
                new LambdaUpdateWrapper<DatasetEntity>()
                        .set(DatasetEntity::getNativeMigrationToken, token)
                        .set(DatasetEntity::getNativeMigrationUntil, now.plusMinutes(30))
                        .eq(DatasetEntity::getTenantId, tenant)
                        .eq(DatasetEntity::getId, datasetId)
                        .eq(DatasetEntity::getVectorEngine, "SPRING_AI")
                        .and(lock -> lock.isNull(DatasetEntity::getNativeMigrationUntil)
                                .or()
                                .lt(DatasetEntity::getNativeMigrationUntil, now)));
        if (acquired != 1) {
            if ("AGENTSCOPE".equals(datasets.require(tenant, datasetId).getVectorEngine()))
                return new Result(datasetId, 0, false, true);
            throw new io.aigoodle.common.exception.PlatformException(
                    "vector_migration_busy", "A native index migration is already running", null);
        }
        try {
            return copyAndActivate(dataset, token);
        } finally {
            datasetMapper.update(
                    null,
                    new LambdaUpdateWrapper<DatasetEntity>()
                            .set(DatasetEntity::getNativeMigrationToken, null)
                            .set(DatasetEntity::getNativeMigrationUntil, null)
                            .eq(DatasetEntity::getTenantId, tenant)
                            .eq(DatasetEntity::getId, datasetId)
                            .eq(DatasetEntity::getNativeMigrationToken, token));
        }
    }

    private Result copyAndActivate(DatasetEntity dataset, String token) {
        String tenant = dataset.getTenantId(), datasetId = dataset.getId();
        boolean rebuild = stores.requiresNativeReindex();
        int count = 0;
        if (rebuild) {
            var index = stores.getStore(dataset);
            var digest = digest();
            String cursor = null;
            while (true) {
                var batch = page(dataset, cursor);
                if (batch.isEmpty()) break;
                renew(dataset, token);
                for (var segment : batch) update(digest, segment);
                var vectors = batch.stream()
                        .map(segment -> documents.toVectorDocument(dataset, segment))
                        .toList();
                // Some SDK stores insert rather than upsert. The old Spring index remains untouched.
                index.delete(vectors.stream().map(IndexDocument::getId).toList());
                index.add(vectors);
                count += vectors.size();
                cursor = batch.getLast().getId();
            }
            var after = digest();
            cursor = null;
            while (true) {
                var batch = page(dataset, cursor);
                if (batch.isEmpty()) break;
                for (var segment : batch) update(after, segment);
                cursor = batch.getLast().getId();
            }
            if (!Arrays.equals(digest.digest(), after.digest()))
                throw new IllegalStateException(
                        "Knowledge content changed during migration; retry before activating the native index");
        }
        var latest = datasets.require(tenant, datasetId);
        if (!Objects.equals(dataset.getActiveIndexVersionId(), latest.getActiveIndexVersionId())
                || !Objects.equals(dataset.getEmbeddingModelId(), latest.getEmbeddingModelId()))
            throw new IllegalStateException("Knowledge index configuration changed during migration; retry");
        transaction.executeWithoutResult(status -> {
            if (dataset.getActiveIndexVersionId() != null)
                versions.update(
                        null,
                        new LambdaUpdateWrapper<IndexVersionEntity>()
                                .set(IndexVersionEntity::getVectorEngine, "AGENTSCOPE")
                                .eq(IndexVersionEntity::getTenantId, tenant)
                                .eq(IndexVersionEntity::getDatasetId, datasetId)
                                .eq(IndexVersionEntity::getId, dataset.getActiveIndexVersionId()));
            int changed = datasetMapper.update(
                    null,
                    new LambdaUpdateWrapper<DatasetEntity>()
                            .set(DatasetEntity::getVectorEngine, "AGENTSCOPE")
                            .eq(DatasetEntity::getTenantId, tenant)
                            .eq(DatasetEntity::getId, datasetId)
                            .eq(DatasetEntity::getNativeMigrationToken, token)
                            .eq(DatasetEntity::getEmbeddingModelId, dataset.getEmbeddingModelId())
                            .eq(
                                    dataset.getActiveIndexVersionId() != null,
                                    DatasetEntity::getActiveIndexVersionId,
                                    dataset.getActiveIndexVersionId())
                            .isNull(dataset.getActiveIndexVersionId() == null, DatasetEntity::getActiveIndexVersionId));
            if (changed != 1)
                throw new IllegalStateException("Knowledge index activation conflicted with another update");
        });
        return new Result(datasetId, count, !rebuild, false);
    }

    private void renew(DatasetEntity dataset, String token) {
        int updated = datasetMapper.update(
                null,
                new LambdaUpdateWrapper<DatasetEntity>()
                        .set(
                                DatasetEntity::getNativeMigrationUntil,
                                java.time.LocalDateTime.now().plusMinutes(30))
                        .eq(DatasetEntity::getTenantId, dataset.getTenantId())
                        .eq(DatasetEntity::getId, dataset.getId())
                        .eq(DatasetEntity::getNativeMigrationToken, token));
        if (updated != 1) throw new IllegalStateException("Native index migration lease was lost");
    }

    private List<SegmentEntity> page(DatasetEntity dataset, String cursor) {
        return segments.selectList(new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                .eq(SegmentEntity::getDatasetId, dataset.getId())
                .eq(SegmentEntity::getEnabled, true)
                .eq(
                        dataset.getActiveIndexVersionId() != null,
                        SegmentEntity::getIndexVersionId,
                        dataset.getActiveIndexVersionId())
                .isNull(dataset.getActiveIndexVersionId() == null, SegmentEntity::getIndexVersionId)
                .gt(cursor != null, SegmentEntity::getId, cursor)
                .orderByAsc(SegmentEntity::getId)
                .last("LIMIT 200"));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void update(MessageDigest digest, SegmentEntity segment) {
        digest.update(JsonUtils.toJson(Arrays.asList(
                        segment.getId(),
                        segment.getVectorId(),
                        segment.getContent(),
                        segment.getMetadataJson(),
                        segment.getUpdatedAt()))
                .getBytes(StandardCharsets.UTF_8));
    }
}
