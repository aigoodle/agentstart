package io.aigoodle.organization;

import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.memory.MemoryQuery;
import io.aigoodle.memory.MemoryTier;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

/** Confirmation is explicit. Neither memories nor arbitrary strings from tool events are published. */
final class SkillEvidence {
    private final JdbcTemplate jdbc;
    private final AgentRuntimeRegistry runtime;
    private final MemoryManager memory;

    SkillEvidence(JdbcTemplate jdbc, AgentRuntimeRegistry runtime, MemoryManager memory) {
        this.jdbc = jdbc;
        this.runtime = runtime;
        this.memory = memory;
    }

    // Local allowlist. This also prevents disclosing memory contents to an external tag-extraction model.
    private static final List<String> VOCABULARY = List.of(
            "采购", "供应商管理", "比价", "供应链", "库存管理", "财务分析", "报价", "设备诊断", "设备维护", "排程", "排产", "物流", "质量管理", "项目管理", "需求分析",
            "产品设计", "数据分析", "统计分析", "文档撰写", "报告编写", "合同审核", "客户服务", "运营", "翻译", "市场营销", "前端开发", "后端开发", "软件测试", "数据库",
            "流程编排", "知识库", "智能体开发", "Java", "Python", "SQL", "Excel");

    List<String> suggest(String tenant, String user, List<String> existing) {
        Set<String> result = new LinkedHashSet<>();
        var entries = memory.recall(new MemoryQuery(tenant, user, null, null, Set.of(MemoryTier.LONG_TERM), 100));
        var now = Instant.now();
        for (var fact : entries) {
            if (!tenant.equals(fact.tenantId())
                    || !user.equals(fact.ownerId())
                    || fact.expired(now)
                    || fact.tier() != MemoryTier.LONG_TERM) continue;
            for (String tag : VOCABULARY) {
                if (!existing.contains(tag) && fact.content().contains(tag)) result.add(tag);
            }
        }
        return List.copyOf(result);
    }

    List<Map<String, Object>> recent(String tenant, String user) {
        return jdbc.query(
                """
                select source, skill, contribution, created_at from org_skill_evidence
                where tenant_id=? and user_id=? order by created_at desc, skill limit 40
                """,
                (rs, i) -> Map.of(
                        "skill",
                        (Object) rs.getString(2),
                        "source",
                        rs.getString(1),
                        "contribution",
                        rs.getString(3),
                        "createdAt",
                        rs.getLong(4)),
                tenant,
                user);
    }

    /** The caller supplies the run ID attached to the accepted revision, never a client-chosen run or tool owner. */
    void accepted(String tenant, String user, String taskId, String taskType, String contribution, String runId) {
        if (taskType == null || taskType.isBlank() || taskType.length() > 128) return;
        insert(tenant, user, taskId, "TASK", taskType, contribution, runId);
        if (runId == null || runId.isBlank() || !usedCalculator(tenant, runId)) return;
        insert(tenant, user, taskId, "TOOL", "计算器", contribution, runId);
    }

    private boolean usedCalculator(String tenant, String runId) {
        try {
            for (var event : runtime.runEventsForTenant(tenant, runId, 0, 100)) {
                if (!"TOOL_SUCCEEDED".equals(event.type()) || !runId.equals(event.runId())) continue;
                var record = JsonUtils.parseMap(event.payloadJson());
                if ("calculator".equals(record.get("toolName")) && runId.equals(record.get("executionId"))) return true;
            }
        } catch (RuntimeException unavailable) {
            // A pruned execution trace must not invalidate acceptance. Never guess missing tool use.
            return false;
        }
        return false;
    }

    private void insert(
            String tenant, String user, String taskId, String source, String skill, String contribution, String runId) {
        jdbc.update(
                """
                insert into org_skill_evidence(tenant_id,user_id,task_id,source,skill,contribution,run_id,created_at)
                select ?,?,?,?,?,?,?,? where not exists (
                    select 1 from org_skill_evidence where tenant_id=? and user_id=? and task_id=? and source=? and skill=?
                )
                """,
                tenant,
                user,
                taskId,
                source,
                skill,
                contribution,
                runId,
                System.currentTimeMillis(),
                tenant,
                user,
                taskId,
                source,
                skill);
    }
}
