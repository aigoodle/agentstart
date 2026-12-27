package io.aigoodle.knowledge.retrieve;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.SegmentEntity;
import io.aigoodle.knowledge.mapper.SegmentMapper;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Authoritative rows for both dense and sparse hits. Index payloads can lag edits, disables and version changes. */
public record SegmentScope(SegmentMapper mapper, DatasetEntity dataset, Map<String, Object> filter) {

    public boolean active(Object version) {
        return Objects.equals(dataset.getActiveIndexVersionId(), version == null ? null : version.toString());
    }

    private LambdaQueryWrapper<SegmentEntity> visible() {
        String version = dataset.getActiveIndexVersionId();
        return new LambdaQueryWrapper<SegmentEntity>()
                .eq(SegmentEntity::getTenantId, dataset.getTenantId())
                .eq(SegmentEntity::getDatasetId, dataset.getId())
                .eq(version != null, SegmentEntity::getIndexVersionId, version)
                .isNull(version == null, SegmentEntity::getIndexVersionId)
                .and(q -> q.eq(SegmentEntity::getEnabled, true).or().isNull(SegmentEntity::getEnabled))
                .exists(
                        "SELECT 1 FROM goodle_documents d WHERE d.tenant_id = goodle_document_segments.tenant_id "
                                + "AND d.dataset_id = goodle_document_segments.dataset_id "
                                + "AND d.id = goodle_document_segments.document_id AND (d.enabled IS NULL OR d.enabled = TRUE)");
    }

    public Map<String, SegmentEntity> byId(Collection<String> ids) {
        if (ids.isEmpty()) return Map.of();
        var rows = new HashMap<String, SegmentEntity>();
        for (var row : mapper.selectList(visible().in(SegmentEntity::getId, ids))) {
            if (matches(metadata(row))) rows.put(row.getId(), row);
        }
        return rows;
    }

    public Map<String, Object> metadata(SegmentEntity row) {
        var metadata = new LinkedHashMap<String, Object>();
        if (row.getMetadataJson() != null && !row.getMetadataJson().isBlank()) {
            metadata.putAll(JsonUtils.parseMap(row.getMetadataJson()));
        }
        metadata.put("datasetId", row.getDatasetId());
        metadata.put("documentId", row.getDocumentId());
        metadata.put("segmentId", row.getId());
        metadata.put("position", row.getPosition());
        metadata.put("indexVersionId", row.getIndexVersionId());
        metadata.values().removeIf(Objects::isNull);
        return metadata;
    }

    public boolean matches(Map<String, Object> metadata) {
        if (filter == null || filter.isEmpty()) return true;
        for (var entry : filter.entrySet()) {
            Object actual = metadata.get(entry.getKey());
            if (actual == null || !actual.toString().equals(String.valueOf(entry.getValue()))) return false;
        }
        return true;
    }

    /** Rebuild filtered parents from allowed siblings only. A segment-level filter cannot expose hidden children. */
    public String filteredParent(String documentId, Object parentIndex) {
        if (parentIndex == null) return null;
        return mapper
                .selectList(
                        visible().eq(SegmentEntity::getDocumentId, documentId).orderByAsc(SegmentEntity::getPosition))
                .stream()
                .filter(row -> {
                    var values = metadata(row);
                    return parentIndex.equals(values.get("parentIndex")) && matches(values);
                })
                .map(SegmentEntity::getContent)
                .filter(text -> text != null && !text.isBlank())
                .collect(Collectors.joining("\n"));
    }

    public String adjacent(String documentId, Integer position, int window) {
        if (window <= 0 || position == null) return null;
        var rows = mapper.selectList(visible()
                .eq(SegmentEntity::getDocumentId, documentId)
                .between(SegmentEntity::getPosition, Math.max(0, position - window), (long) position + window)
                .orderByAsc(SegmentEntity::getPosition));
        var selected = rows.stream().filter(row -> matches(metadata(row))).toList();
        if (selected.size() <= 1) return null;
        return selected.stream()
                .map(SegmentEntity::getContent)
                .filter(text -> text != null && !text.isBlank())
                .collect(Collectors.joining("\n\n"));
    }
}
