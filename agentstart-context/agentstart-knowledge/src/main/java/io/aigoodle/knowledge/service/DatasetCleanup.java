package io.aigoodle.knowledge.service;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.IndexingService;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Runs under DatasetService's transaction. Failed cleanup retains the dataset for retry. */
public record DatasetCleanup(JdbcTemplate jdbc, IndexingService indexing, List<DatasetDeletionGuard> guards) {
    public void remove(DatasetEntity dataset) {
        String tenant = dataset.getTenantId();
        String id = dataset.getId();
        for (var guard : guards) guard.check(tenant, id);
        var busy = jdbc.queryForObject(
                """
                SELECT COUNT(*) FROM goodle_documents WHERE tenant_id = ? AND dataset_id = ?
                AND status IN ('PENDING','PARSING','CHUNKING','INDEXING')
                """,
                Integer.class,
                tenant,
                id);
        if (busy != null && busy > 0) throw new PlatformException("dataset_in_use", "知识库仍有文档正在导入。", null);
        jdbc.update(
                "DELETE FROM goodle_document_ingest_queue WHERE tenant_id = ? AND dataset_id = ? AND status <> 'CLAIMED'",
                tenant,
                id);
        if (jdbc.queryForObject(
                        "SELECT COUNT(*) FROM goodle_document_ingest_queue WHERE tenant_id = ? AND dataset_id = ?",
                        Integer.class,
                        tenant,
                        id)
                > 0) throw new PlatformException("dataset_in_use", "知识库任务正在运行。", null);
        indexing.removeDataset(dataset);
        for (String table :
                List.of("goodle_embeddings", "goodle_documents", "goodle_index_versions", "goodle_dataset_query")) {
            int removed = jdbc.update("DELETE FROM " + table + " WHERE tenant_id = ? AND dataset_id = ?", tenant, id);
            LoggerFactory.getLogger(DatasetCleanup.class)
                    .info("Dataset cleanup tenant={} dataset={} table={} removed={}", tenant, id, table, removed);
        }
    }
}
