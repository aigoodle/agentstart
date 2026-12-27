package io.aigoodle.knowledge.index;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.chunk.Chunk;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.KnowledgeDocumentEntity;
import io.aigoodle.knowledge.entity.SegmentEntity;
import io.aigoodle.knowledge.mapper.SegmentMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists chunks as segments and, for high-quality datasets, embeds and stores them
 * in the dataset's vector store.
 */
@Transactional
public class IndexingService {

    private static final Logger logger = LoggerFactory.getLogger(IndexingService.class);

    private final SegmentMapper segmentMapper;
    private final VectorStoreManager vectorStoreManager;
    private final SegmentIndexDocumentMapper documentMapper;

    public IndexingService(SegmentMapper segmentMapper, VectorStoreManager vectorStoreManager) {
        this.segmentMapper = segmentMapper;
        this.vectorStoreManager = vectorStoreManager;
        this.documentMapper = new SegmentIndexDocumentMapper();
    }

    /** For legacy documents, only replace rows that can be reproduced from their source. */
    public void requireUnmodified(DatasetEntity dataset, KnowledgeDocumentEntity document, List<Chunk> chunks) {
        var rows = segmentMapper.selectList(active(dataset)
                .eq(SegmentEntity::getDocumentId, document.getId())
                .orderByAsc(SegmentEntity::getPosition));
        if (rows.size() == chunks.size()
                && java.util.stream.IntStream.range(0, rows.size())
                        .allMatch(i -> Objects.equals(
                                        rows.get(i).getContent(), chunks.get(i).getContent())
                                && Objects.equals(rows.get(i).getEnabled(), document.getEnabled()))) return;
        throw new io.aigoodle.common.exception.PlatformException(
                "document_unverified_edits", "旧文档分段与原文件不一致，请作为新文档导入以保留原有内容。", null);
    }

    public int index(DatasetEntity dataset, KnowledgeDocumentEntity document, List<Chunk> chunks) {
        return index(dataset, document, chunks, dataset.getActiveIndexVersionId());
    }

    /** Writes into a rebuilding generation without making it visible to queries. */
    public int index(
            DatasetEntity dataset, KnowledgeDocumentEntity document, List<Chunk> chunks, String indexVersionId) {
        List<IndexDocument> vectorDocuments = new ArrayList<>();
        List<String> insertedSegmentIds = new ArrayList<>();
        boolean vectorIndexAvailable = vectorStoreManager.hasVectorIndex(dataset);

        if (chunks.isEmpty()) throw new IllegalArgumentException("没有可索引的分段，请检查解析结果和分段规则。");
        List<SegmentEntity> stale = segmentMapper.selectList(
                versionScope(dataset, indexVersionId).eq(SegmentEntity::getDocumentId, document.getId()));
        try {
            for (Chunk chunk : chunks) {
                SegmentEntity segment = documentMapper.fromChunk(dataset, document, chunk, indexVersionId);
                if (!segment.getEnabled()) markDocumentDisabled(segment, true);
                segmentMapper.insert(segment);
                insertedSegmentIds.add(segment.getId());
                if (vectorIndexAvailable && segment.getEnabled()) {
                    vectorDocuments.add(documentMapper.toVectorDocument(dataset, segment));
                }
            }

            if (!vectorDocuments.isEmpty()) {
                logger.debug(
                        "Embedding and storing {} vectors for document {}", vectorDocuments.size(), document.getId());
                vectorStoreManager.getStore(dataset).add(vectorDocuments);
            }
            // Stage the complete replacement first, so failed embedding leaves the old index intact.
            if (!stale.isEmpty()) {
                segmentMapper.delete(versionScope(dataset, indexVersionId)
                        .in(
                                SegmentEntity::getId,
                                stale.stream().map(SegmentEntity::getId).toList()));
                deleteVectors(dataset, stale);
            }
            return chunks.size();
        } catch (RuntimeException exception) {
            // DB succeeded but vector write failed: remove both sides before retry.
            if (!vectorDocuments.isEmpty()) {
                try {
                    vectorStoreManager
                            .getStore(dataset)
                            .delete(vectorDocuments.stream()
                                    .map(IndexDocument::getId)
                                    .toList());
                } catch (Exception cleanupFailure) {
                    logger.warn(
                            "Orphan vector cleanup failed for document {}: {}",
                            document.getId(),
                            cleanupFailure.getMessage());
                }
            }
            if (!insertedSegmentIds.isEmpty()) {
                segmentMapper.delete(new LambdaQueryWrapper<SegmentEntity>()
                        .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                        .in(SegmentEntity::getId, insertedSegmentIds));
            }
            throw exception;
        }
    }

    private static LambdaQueryWrapper<SegmentEntity> versionScope(DatasetEntity dataset, String version) {
        return new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                .eq(SegmentEntity::getDatasetId, dataset.getId())
                .eq(version != null, SegmentEntity::getIndexVersionId, version)
                .isNull(version == null, SegmentEntity::getIndexVersionId);
    }

    private static LambdaQueryWrapper<SegmentEntity> active(DatasetEntity dataset) {
        return versionScope(dataset, dataset.getActiveIndexVersionId());
    }

    private static LambdaQueryWrapper<SegmentEntity> active(String tenantId) {
        return new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, tenantId)
                .exists(
                        "SELECT 1 FROM goodle_dataset d WHERE d.tenant_id = goodle_document_segments.tenant_id "
                                + "AND d.id = goodle_document_segments.dataset_id AND "
                                + "(d.active_index_version_id = goodle_document_segments.index_version_id "
                                + "OR (d.active_index_version_id IS NULL AND goodle_document_segments.index_version_id IS NULL))");
    }

    private void deleteVectors(DatasetEntity dataset, List<SegmentEntity> rows) {
        if (!vectorStoreManager.hasVectorIndex(dataset)) return;
        var ids = rows.stream()
                .map(SegmentEntity::getVectorId)
                .filter(Objects::nonNull)
                .toList();
        if (!ids.isEmpty()) vectorStoreManager.getStore(dataset).delete(ids);
    }

    /** Read paginated segments for a document — powers the frontend "chunks" tab. */
    public List<SegmentEntity> listSegments(String documentId, int page, int pageSize) {
        return listSegments(UserContextHolder.currentTenantId(), documentId, page, pageSize);
    }

    public List<SegmentEntity> listSegments(String tenantId, String documentId, int page, int pageSize) {
        long offset = (page - 1L) * pageSize;
        return segmentMapper.selectList(active(tenantId)
                .eq(SegmentEntity::getDocumentId, documentId)
                .orderByAsc(SegmentEntity::getPosition)
                .last("limit " + pageSize + " offset " + offset));
    }

    public List<SegmentEntity> listSegmentsByDataset(String tenantId, String datasetId) {
        return segmentMapper.selectList(active(tenantId)
                .eq(SegmentEntity::getDatasetId, datasetId)
                .orderByAsc(SegmentEntity::getDocumentId)
                .orderByAsc(SegmentEntity::getPosition));
    }

    public void removeDocument(DatasetEntity dataset, String documentId) {
        var query = new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                .eq(SegmentEntity::getDatasetId, dataset.getId())
                .eq(SegmentEntity::getDocumentId, documentId);
        deleteVectors(dataset, segmentMapper.selectList(query));
        segmentMapper.delete(query);
    }

    public void removeDataset(DatasetEntity dataset) {
        var query = new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                .eq(SegmentEntity::getDatasetId, dataset.getId());
        deleteVectors(dataset, segmentMapper.selectList(query));
        segmentMapper.delete(query);
        vectorStoreManager.evict(dataset.getTenantId(), dataset.getId());
    }

    private SegmentEntity ownedSegment(DatasetEntity dataset, String segmentId) {
        return segmentMapper.selectOne(active(dataset).eq(SegmentEntity::getId, segmentId));
    }

    public SegmentEntity updateSegment(DatasetEntity dataset, String segmentId, String content) {
        SegmentEntity segment = ownedSegment(dataset, segmentId);
        if (segment == null) return null;
        if (content == null || content.isBlank()) throw new IllegalArgumentException("分段内容不能为空。");
        documentMapper.updateContent(segment, content);
        if (Boolean.TRUE.equals(segment.getEnabled()) && vectorStoreManager.hasVectorIndex(dataset)) {
            replaceVectors(dataset, List.of(segment));
        } else {
            updateOwned(segment);
        }
        refreshParent(dataset, segment);
        return segment;
    }

    public void deleteSegment(DatasetEntity dataset, String segmentId) {
        SegmentEntity segment = ownedSegment(dataset, segmentId);
        if (segment == null) return;
        if (segmentMapper.delete(active(dataset).eq(SegmentEntity::getId, segmentId)) != 1) {
            throw new IllegalStateException("分段已变更，请刷新后重试。");
        }
        refreshParent(dataset, segment);
        deleteVectors(dataset, List.of(segment));
    }

    private void refreshParent(DatasetEntity dataset, SegmentEntity changed) {
        Object parent = documentMapper.decodeMetadata(changed.getMetadataJson()).get("parentIndex");
        if (parent == null) return;
        List<SegmentEntity> siblings = segmentMapper
                .selectList(active(dataset)
                        .eq(SegmentEntity::getDocumentId, changed.getDocumentId())
                        .orderByAsc(SegmentEntity::getPosition))
                .stream()
                .filter(row -> parent.equals(
                        documentMapper.decodeMetadata(row.getMetadataJson()).get("parentIndex")))
                .toList();
        String content = siblings.stream()
                .filter(row -> !Boolean.FALSE.equals(row.getEnabled()))
                .map(SegmentEntity::getContent)
                .collect(java.util.stream.Collectors.joining("\n"));
        for (SegmentEntity row : siblings) {
            var metadata = documentMapper.decodeMetadata(row.getMetadataJson());
            if (content.isEmpty()) metadata.remove("parentContent");
            else metadata.put("parentContent", content);
            row.setMetadataJson(JsonUtils.toJson(metadata));
            if (row.getId().equals(changed.getId())) changed.setMetadataJson(row.getMetadataJson());
            segmentMapper.update(
                    null,
                    new LambdaUpdateWrapper<SegmentEntity>()
                            .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                            .eq(SegmentEntity::getId, row.getId())
                            .set(SegmentEntity::getMetadataJson, row.getMetadataJson()));
        }
    }

    public SegmentEntity setSegmentEnabled(DatasetEntity dataset, String segmentId, boolean enabled) {
        SegmentEntity segment = ownedSegment(dataset, segmentId);
        if (segment == null || Boolean.TRUE.equals(segment.getEnabled()) == enabled) return segment;
        segment.setEnabled(enabled);
        updateOwned(segment);
        refreshParent(dataset, segment);
        if (vectorStoreManager.hasVectorIndex(dataset)) {
            if (enabled)
                vectorStoreManager.getStore(dataset).add(List.of(documentMapper.toVectorDocument(dataset, segment)));
            else deleteVectors(dataset, List.of(segment));
        }
        return segment;
    }

    private void markDocumentDisabled(SegmentEntity segment, boolean disabled) {
        var metadata = documentMapper.decodeMetadata(segment.getMetadataJson());
        if (disabled) metadata.put("disabledByDocument", true);
        else metadata.remove("disabledByDocument");
        segment.setMetadataJson(JsonUtils.toJson(metadata));
    }

    public int setDocumentEnabled(DatasetEntity dataset, String documentId, boolean enabled) {
        var rows = segmentMapper.selectList(active(dataset).eq(SegmentEntity::getDocumentId, documentId));
        List<SegmentEntity> changed = new ArrayList<>();
        for (SegmentEntity row : rows) {
            if (Boolean.TRUE.equals(row.getEnabled()) == enabled) continue;
            if (enabled
                    && !Boolean.TRUE.equals(
                            documentMapper.decodeMetadata(row.getMetadataJson()).get("disabledByDocument"))) continue;
            markDocumentDisabled(row, !enabled);
            row.setEnabled(enabled);
            updateOwned(row);
            changed.add(row);
        }
        if (!changed.isEmpty() && vectorStoreManager.hasVectorIndex(dataset)) {
            if (enabled)
                vectorStoreManager
                        .getStore(dataset)
                        .add(changed.stream()
                                .map(row -> documentMapper.toVectorDocument(dataset, row))
                                .toList());
            else deleteVectors(dataset, changed);
        }
        return changed.size();
    }

    public SegmentEntity getSegment(String segmentId) {
        return getSegment(UserContextHolder.currentTenantId(), segmentId);
    }

    public SegmentEntity getSegment(String tenantId, String segmentId) {
        return segmentMapper.selectOne(
                active(tenantId).eq(SegmentEntity::getId, segmentId).last("LIMIT 1"));
    }

    /**
     * Append a manually-authored chunk to an existing document, embed it, and
     * insert it into the dataset's vector store. Position is set to
     * {@code max(existing) + 1} so the new chunk sits at the end.
     */
    public SegmentEntity appendSegment(DatasetEntity dataset, KnowledgeDocumentEntity document, String content) {
        if (Boolean.FALSE.equals(document.getEnabled()) || content == null || content.isBlank()) {
            throw new IllegalArgumentException("请先启用文档并提供非空分段内容。");
        }
        List<SegmentEntity> existing =
                segmentMapper.selectList(active(dataset).eq(SegmentEntity::getDocumentId, document.getId()));
        int nextPosition = existing.stream()
                        .mapToInt(segment -> segment.getPosition() == null ? 0 : segment.getPosition())
                        .max()
                        .orElse(-1)
                + 1;

        SegmentEntity segment = documentMapper.manualSegment(dataset, document, content, nextPosition);
        segmentMapper.insert(segment);

        if (vectorStoreManager.hasVectorIndex(dataset)) {
            vectorStoreManager.getStore(dataset).add(List.of(documentMapper.toVectorDocument(dataset, segment)));
        }
        return segment;
    }

    public int reembedDocument(DatasetEntity dataset, String documentId) {
        if (!vectorStoreManager.hasVectorIndex(dataset)) return 0;
        var rows = segmentMapper.selectList(
                active(dataset).eq(SegmentEntity::getDocumentId, documentId).eq(SegmentEntity::getEnabled, true));
        if (!rows.isEmpty()) replaceVectors(dataset, rows);
        return rows.size();
    }

    private void replaceVectors(DatasetEntity dataset, List<SegmentEntity> rows) {
        var store = vectorStoreManager.getStore(dataset);
        var oldIds = rows.stream()
                .map(SegmentEntity::getVectorId)
                .filter(Objects::nonNull)
                .toList();
        rows.forEach(row -> row.setVectorId(UUID.randomUUID().toString()));
        var replacements = rows.stream()
                .map(row -> documentMapper.toVectorDocument(dataset, row))
                .toList();
        try {
            store.add(replacements);
            rows.forEach(this::updateOwned);
            if (!oldIds.isEmpty()) store.delete(oldIds);
        } catch (RuntimeException e) {
            try {
                store.delete(replacements.stream().map(IndexDocument::getId).toList());
            } catch (RuntimeException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
            }
            throw e;
        }
    }

    private void updateOwned(SegmentEntity segment) {
        segmentMapper.update(
                segment,
                new LambdaUpdateWrapper<SegmentEntity>()
                        .eq(SegmentEntity::getTenantId, segment.getTenantId())
                        .eq(SegmentEntity::getId, segment.getId()));
    }
}
