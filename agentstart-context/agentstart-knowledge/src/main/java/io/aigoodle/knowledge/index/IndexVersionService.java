package io.aigoodle.knowledge.index;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.IndexVersionEntity;
import io.aigoodle.knowledge.entity.KnowledgeDocumentEntity;
import io.aigoodle.knowledge.entity.SegmentEntity;
import io.aigoodle.knowledge.enums.DocumentStatus;
import io.aigoodle.knowledge.enums.IndexVersionStatus;
import io.aigoodle.knowledge.mapper.DatasetMapper;
import io.aigoodle.knowledge.mapper.IndexVersionMapper;
import io.aigoodle.knowledge.mapper.KnowledgeDocumentMapper;
import io.aigoodle.knowledge.mapper.SegmentMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.annotation.Transactional;

/** Owns blue/green index creation, atomic activation and rollback. */
public class IndexVersionService {
    private final IndexVersionMapper versionMapper;
    private final DatasetMapper datasetMapper;
    private final VectorStoreManager stores;
    private final KnowledgeDocumentMapper documents;
    private final SegmentMapper segments;

    public IndexVersionService(IndexVersionMapper versionMapper, DatasetMapper datasetMapper) {
        this(versionMapper, datasetMapper, null);
    }

    public IndexVersionService(
            IndexVersionMapper versionMapper, DatasetMapper datasetMapper, VectorStoreManager stores) {
        this(versionMapper, datasetMapper, stores, null, null);
    }

    public IndexVersionService(
            IndexVersionMapper versionMapper,
            DatasetMapper datasetMapper,
            VectorStoreManager stores,
            KnowledgeDocumentMapper documents,
            SegmentMapper segments) {
        this.documents = documents;
        this.segments = segments;
        this.versionMapper = versionMapper;
        this.datasetMapper = datasetMapper;
        this.stores = stores;
    }

    public IndexVersionEntity beginRebuild(
            String tenantId,
            String datasetId,
            String version,
            String embeddingModelVersion,
            String chunkingRuleVersion,
            String contentChecksum) {
        IndexVersionEntity entity = new IndexVersionEntity();
        entity.setTenantId(tenantId);
        entity.setDatasetId(datasetId);
        entity.setVersion(version);
        entity.setEmbeddingModelVersion(embeddingModelVersion);
        entity.setChunkingRuleVersion(chunkingRuleVersion);
        entity.setContentChecksum(contentChecksum);
        entity.setStatus(IndexVersionStatus.REBUILDING);
        entity.setDocumentCount(0);
        entity.setSegmentCount(0);
        versionMapper.insert(entity);
        return entity;
    }

    /** Only the index writer may seal a staged generation. There is no user-facing status override. */
    @Transactional
    public void markReady(String tenantId, String datasetId, String versionId) {
        DatasetEntity dataset = lockedDataset(tenantId, datasetId);
        IndexVersionEntity target = require(tenantId, datasetId, versionId);
        if (target.getStatus() != IndexVersionStatus.REBUILDING) throw new IllegalStateException("索引未处于构建状态。");
        Coverage coverage = verify(dataset, versionId);
        versionMapper.update(
                null,
                new LambdaUpdateWrapper<IndexVersionEntity>()
                        .set(IndexVersionEntity::getStatus, IndexVersionStatus.READY)
                        .set(IndexVersionEntity::getDocumentCount, coverage.documents())
                        .set(IndexVersionEntity::getSegmentCount, coverage.segments())
                        .eq(IndexVersionEntity::getTenantId, tenantId)
                        .eq(IndexVersionEntity::getId, versionId));
    }

    private record Coverage(int documents, int segments) {}

    private Coverage verify(DatasetEntity dataset, String versionId) {
        if (documents == null || segments == null) throw new IllegalStateException("缺少索引校验服务。");
        var all = documents.selectList(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getTenantId, dataset.getTenantId())
                .eq(KnowledgeDocumentEntity::getDatasetId, dataset.getId())
                .ne(KnowledgeDocumentEntity::getStatus, DocumentStatus.FAILED));
        var rows = segments.selectList(new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                .eq(SegmentEntity::getDatasetId, dataset.getId())
                .eq(SegmentEntity::getIndexVersionId, versionId));
        if (all.isEmpty() || rows.isEmpty()) throw new IllegalStateException("空索引无法激活。");
        // A same-size generation can still be stale after an edit or a disable.
        String activeVersion = dataset.getActiveIndexVersionId();
        var active = segments.selectList(new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                .eq(SegmentEntity::getDatasetId, dataset.getId())
                .eq(activeVersion != null, SegmentEntity::getIndexVersionId, activeVersion)
                .isNull(activeVersion == null, SegmentEntity::getIndexVersionId));
        record Location(String documentId, Integer position) {}
        var current = new HashMap<Location, SegmentEntity>();
        for (var row : active) current.put(new Location(row.getDocumentId(), row.getPosition()), row);
        var counts = new HashMap<String, Integer>();
        var enabled = new java.util.HashSet<String>();
        var vectors = new java.util.HashSet<String>();
        for (var row : rows) {
            var original = current.remove(new Location(row.getDocumentId(), row.getPosition()));
            if (original == null
                    || !Objects.equals(original.getEnabled(), row.getEnabled())
                    || !Objects.equals(original.getContent(), row.getContent())) {
                throw new IllegalStateException("候选版本与当前内容或分段启用状态不一致，请重新构建。");
            }
            counts.merge(row.getDocumentId(), 1, Integer::sum);
            if (!Boolean.FALSE.equals(row.getEnabled())) {
                enabled.add(row.getDocumentId());
                if (row.getVectorId() == null || row.getVectorId().isBlank() || !vectors.add(row.getVectorId())) {
                    throw new IllegalStateException("候选索引缺少有效向量标识。");
                }
            }
        }
        for (var doc : all) {
            if (doc.getStatus() != DocumentStatus.COMPLETED
                    || !Objects.equals(counts.remove(doc.getId()), doc.getSegmentCount())
                    || (enabled.contains(doc.getId()) && Boolean.FALSE.equals(doc.getEnabled()))) {
                throw new IllegalStateException("候选索引的文档覆盖、分段数或启用状态不一致。");
            }
        }
        if (!counts.isEmpty() || !current.isEmpty() || vectors.isEmpty()) {
            throw new IllegalStateException("候选索引包含已失效文档或缺少可见分段。");
        }
        if (stores != null) stores.verifyStoredVectors(dataset, vectors);
        return new Coverage(all.size(), rows.size());
    }

    private DatasetEntity lockedDataset(String tenantId, String datasetId) {
        DatasetEntity dataset = datasetMapper.selectOne(new LambdaQueryWrapper<DatasetEntity>()
                .eq(DatasetEntity::getTenantId, tenantId)
                .eq(DatasetEntity::getId, datasetId)
                .last("FOR UPDATE"));
        if (dataset == null) throw new IllegalArgumentException("Dataset not found: " + datasetId);
        return dataset;
    }

    @Transactional
    public void activate(String tenantId, String datasetId, String versionId) {
        DatasetEntity dataset = lockedDataset(tenantId, datasetId);
        IndexVersionEntity target = require(tenantId, datasetId, versionId);
        if (stores != null) {
            dataset.setVectorEngine(target.getVectorEngine());
            stores.requireSearchable(dataset);
        }
        if (target.getStatus() != IndexVersionStatus.READY && target.getStatus() != IndexVersionStatus.RETIRED) {
            throw new IllegalStateException("仅允许激活已验证或已退役的索引。");
        }
        Coverage coverage = verify(dataset, versionId);
        if (!Objects.equals(target.getDocumentCount(), coverage.documents())
                || !Objects.equals(target.getSegmentCount(), coverage.segments())) {
            throw new IllegalStateException("索引校验后内容已变化，请重新构建。");
        }
        versionMapper.update(
                null,
                new LambdaUpdateWrapper<IndexVersionEntity>()
                        .set(IndexVersionEntity::getStatus, IndexVersionStatus.RETIRED)
                        .eq(IndexVersionEntity::getTenantId, tenantId)
                        .eq(IndexVersionEntity::getDatasetId, datasetId)
                        .eq(IndexVersionEntity::getStatus, IndexVersionStatus.ACTIVE));
        versionMapper.update(
                null,
                new LambdaUpdateWrapper<IndexVersionEntity>()
                        .set(IndexVersionEntity::getStatus, IndexVersionStatus.ACTIVE)
                        .eq(IndexVersionEntity::getTenantId, tenantId)
                        .eq(IndexVersionEntity::getId, versionId));
        datasetMapper.update(
                null,
                new LambdaUpdateWrapper<DatasetEntity>()
                        .set(DatasetEntity::getActiveIndexVersionId, versionId)
                        .set(DatasetEntity::getVectorEngine, target.getVectorEngine())
                        .eq(DatasetEntity::getTenantId, tenantId)
                        .eq(DatasetEntity::getId, datasetId));
    }

    public void markFailed(String tenantId, String datasetId, String versionId, String error) {
        if (require(tenantId, datasetId, versionId).getStatus() != IndexVersionStatus.REBUILDING) {
            throw new IllegalStateException("只有正在构建的索引可以标记为失败。");
        }
        versionMapper.update(
                null,
                new LambdaUpdateWrapper<IndexVersionEntity>()
                        .set(IndexVersionEntity::getStatus, IndexVersionStatus.FAILED)
                        .set(IndexVersionEntity::getErrorMessage, error)
                        .eq(IndexVersionEntity::getTenantId, tenantId)
                        .eq(IndexVersionEntity::getId, versionId));
    }

    public List<IndexVersionEntity> list(String tenantId, String datasetId) {
        return versionMapper.selectList(new LambdaQueryWrapper<IndexVersionEntity>()
                .eq(IndexVersionEntity::getTenantId, tenantId)
                .eq(IndexVersionEntity::getDatasetId, datasetId)
                .orderByDesc(IndexVersionEntity::getCreatedAt));
    }

    private IndexVersionEntity require(String tenantId, String datasetId, String versionId) {
        IndexVersionEntity entity = versionMapper.selectOne(new LambdaQueryWrapper<IndexVersionEntity>()
                .eq(IndexVersionEntity::getTenantId, tenantId)
                .eq(IndexVersionEntity::getDatasetId, datasetId)
                .eq(IndexVersionEntity::getId, versionId)
                .last("LIMIT 1"));
        if (entity == null) throw new IllegalArgumentException("Index version not found: " + versionId);
        return entity;
    }
}
