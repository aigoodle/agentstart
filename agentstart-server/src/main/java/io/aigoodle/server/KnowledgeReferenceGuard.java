package io.aigoodle.server;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.knowledge.service.DatasetDeletionGuard;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Check static references in current app configurations, workflow drafts and deployed snapshots. */
@Component
final class KnowledgeReferenceGuard implements DatasetDeletionGuard {
    private final JdbcTemplate jdbc;

    KnowledgeReferenceGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void check(String tenantId, String datasetId) {
        String reference = "%\"" + datasetId + "\"%";
        var apps = jdbc.queryForList(
                """
                SELECT a.name FROM goodle_apps a JOIN goodle_app_model_configs m
                ON a.id = m.app_id AND a.tenant_id = m.tenant_id
                WHERE a.tenant_id = ? AND m.dataset_ids_json LIKE ?
                """,
                String.class,
                tenantId,
                reference);
        if (!apps.isEmpty())
            throw new PlatformException("dataset_referenced", "请先解除应用对知识库的引用 · " + apps.getFirst(), null);
        var versions = jdbc.queryForList(
                """
                SELECT a.name FROM goodle_apps a JOIN goodle_agent_versions v
                ON a.id = v.app_id AND a.tenant_id = v.tenant_id
                WHERE a.tenant_id = ? AND v.status = 'ACTIVE' AND v.definition_json LIKE ?
                """,
                String.class,
                tenantId,
                "%" + datasetId + "%");
        if (!versions.isEmpty())
            throw new PlatformException("dataset_referenced", "请先更新已发布的智能体 · " + versions.getFirst(), null);
        var workflows = jdbc.queryForList(
                """
                SELECT w.name FROM goodle_workflows w
                LEFT JOIN goodle_apps a ON a.tenant_id = w.tenant_id AND a.id = w.app_id
                WHERE w.tenant_id = ? AND (w.version = 'draft' OR w.id = a.workflow_id OR w.app_id IS NULL)
                  AND w.graph LIKE ?
                """,
                String.class,
                tenantId,
                reference);
        if (!workflows.isEmpty())
            throw new PlatformException("dataset_referenced", "请先解除工作流对知识库的引用 · " + workflows.getFirst(), null);
    }
}
