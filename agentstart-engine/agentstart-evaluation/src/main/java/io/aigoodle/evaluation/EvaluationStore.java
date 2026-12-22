package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable execution ledger. Writers fence on the run row so cancellation wins over late completions. */
final class EvaluationStore {
    private final JdbcTemplate db;
    final TransactionTemplate tx;

    EvaluationStore(JdbcTemplate db, TransactionTemplate tx) {
        this.db = db;
        this.tx = tx;
    }

    record Run(
            String id,
            ObjectNode plan,
            String planHash,
            String targetHash,
            String status,
            String operation,
            String parentId,
            int planned,
            int completed,
            ObjectNode summary,
            String baselineBy,
            String error,
            long created,
            long updated) {
        boolean active() {
            return status.equals("RUNNING") || status.equals("QUEUED");
        }

        ObjectNode view() {
            ObjectNode result = object().put("id", id)
                    .put("name", plan.path("name").asText())
                    .put("status", status)
                    .put("operation", operation)
                    .put("parentId", parentId)
                    .put("plannedCount", planned)
                    .put("completedCount", completed)
                    .put("baseline", baselineBy != null)
                    .put("baselineBy", baselineBy)
                    .put("error", error)
                    .put("createdAt", iso(created))
                    .put("updatedAt", iso(updated))
                    .put("targetHash", targetHash)
                    .put("planHash", planHash);
            ObjectNode publicPlan = plan.deepCopy();
            publicPlan.remove("observations");
            result.set("plan", publicPlan);
            result.set("summary", summary);
            return result;
        }
    }

    private static Run read(ResultSet rs, int pos) throws SQLException {
        return new Run(
                rs.getString("id"),
                parse(rs.getString("plan_json")),
                rs.getString("plan_hash"),
                rs.getString("target_hash"),
                rs.getString("status"),
                rs.getString("operation"),
                rs.getString("parent_id"),
                rs.getInt("planned_count"),
                rs.getInt("completed_count"),
                parse(rs.getString("summary_json")),
                rs.getString("baseline_by"),
                rs.getString("error_text"),
                rs.getLong("created_at"),
                rs.getLong("updated_at"));
    }

    private static final String OWN =
            """
        SELECT id,plan_json,plan_hash,target_hash,status,operation,parent_id,planned_count,
               completed_count,summary_json,baseline_by,error_text,created_at,updated_at
          FROM goodle_eval_runs WHERE tenant_id=? AND created_by=?
        """;

    Run find(String id) {
        return find(id, false);
    }

    Run find(String id, boolean lock) {
        return db
                .query(OWN + " AND id=?" + (lock ? " FOR UPDATE" : ""), EvaluationStore::read, tenant(), actor(), id)
                .stream()
                .findFirst()
                .orElseThrow(EvalData::missing);
    }

    List<Run> list() {
        return db.query(OWN + " ORDER BY created_at DESC,id DESC", EvaluationStore::read, tenant(), actor());
    }

    ObjectNode replay(String runId) {
        return parse(db.queryForObject(
                "SELECT offline_json FROM goodle_eval_runs WHERE tenant_id=? AND created_by=? AND id=?",
                String.class,
                tenant(),
                actor(),
                runId));
    }

    boolean running(String runId) {
        return Integer.valueOf(1)
                .equals(db.queryForObject(
                        "SELECT COUNT(*) FROM goodle_eval_runs WHERE tenant_id=? AND created_by=? AND id=? AND status='RUNNING'",
                        Integer.class,
                        tenant(),
                        actor(),
                        runId));
    }

    Run byRequest(String request) {
        return db.query(OWN + " AND request_id=?", EvaluationStore::read, tenant(), actor(), request).stream()
                .findFirst()
                .orElse(null);
    }

    String runFor(String itemId) {
        return db
                .query(
                        "SELECT run_id FROM goodle_eval_run_items WHERE tenant_id=? AND id=?",
                        (rs, i) -> rs.getString(1),
                        tenant(),
                        itemId)
                .stream()
                .findFirst()
                .orElseThrow(EvalData::missing);
    }

    record Work(String id, JsonNode testCase, int repeatNo, JsonNode source) {}

    List<Work> create(
            String runId,
            String requestId,
            EvaluationPlan.Prepared prepared,
            String operation,
            String parent,
            List<JsonNode> sources) {
        return tx.execute(t -> {
            long now = System.currentTimeMillis();
            ObjectNode metadata = prepared.plan().deepCopy();
            JsonNode records = metadata.remove("observations");
            db.update(
                    """
                INSERT INTO goodle_eval_runs (id,tenant_id,created_by,request_id,version_id,parent_id,operation,plan_json,offline_json,
                plan_hash,target_hash,status,planned_count,completed_count,created_at,updated_at,lease_until)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,'QUEUED',?,0,?,?,?)
                """,
                    runId,
                    tenant(),
                    actor(),
                    requestId,
                    prepared.plan().path("versionId").asText(),
                    parent,
                    operation,
                    metadata.toString(),
                    records == null ? null : records.toString(),
                    prepared.hash(),
                    prepared.targetHash(),
                    prepared.count(),
                    now,
                    now,
                    now + 120000);
            Map<String, JsonNode> sourceByKey = new HashMap<>();
            for (var s : sources)
                sourceByKey.put(
                        s.path("repeatNo").asInt() + "/" + s.path("caseKey").asText(), s);
            List<Object[]> rows = new ArrayList<>();
            List<Work> work = new ArrayList<>();
            for (JsonNode c : prepared.cases()) {
                String key = c.path("caseKey").asText();
                for (int repeat = 1; repeat <= prepared.plan().path("repeats").asInt(); repeat++) {
                    String itemId = id();
                    var source = sourceByKey.get(repeat + "/" + key);
                    if (parent != null) require(source != null, "来源用例缺失");
                    rows.add(new Object[] {
                        itemId,
                        tenant(),
                        runId,
                        key,
                        repeat,
                        source == null ? null : source.path("id").asText()
                    });
                    work.add(new Work(itemId, c, repeat, source));
                }
            }
            db.batchUpdate(
                    "INSERT INTO goodle_eval_run_items (id,tenant_id,run_id,case_key,repeat_no,status,source_item_id) VALUES (?,?,?,?,?,'QUEUED',?)",
                    rows);
            return work;
        });
    }

    boolean begin(String runId, int timeout) {
        return db.update(
                        "UPDATE goodle_eval_runs SET status='RUNNING',lease_until=? WHERE tenant_id=? AND created_by=? AND id=? AND status='QUEUED'",
                        lease(timeout),
                        tenant(),
                        actor(),
                        runId)
                == 1;
    }

    void renewQueued(String runId) {
        db.update(
                "UPDATE goodle_eval_runs SET lease_until=? WHERE tenant_id=? AND created_by=? AND id=? AND status='QUEUED'",
                System.currentTimeMillis() + 120_000,
                tenant(),
                actor(),
                runId);
    }

    private static long lease(int timeout) {
        return System.currentTimeMillis() + (timeout + 120L) * 1000;
    }

    boolean startItem(String runId, String itemId, int timeout) {
        return Boolean.TRUE.equals(tx.execute(t -> {
            if (db.update(
                            "UPDATE goodle_eval_runs SET lease_until=? WHERE tenant_id=? AND created_by=? AND id=? AND status='RUNNING'",
                            lease(timeout),
                            tenant(),
                            actor(),
                            runId)
                    != 1) return false;
            return db.update(
                            "UPDATE goodle_eval_run_items SET status='RUNNING',started_at=? WHERE tenant_id=? AND run_id=? AND id=? AND status='QUEUED'",
                            System.currentTimeMillis(),
                            tenant(),
                            runId,
                            itemId)
                    == 1;
        }));
    }

    void finishItem(String runId, String itemId, JsonNode observation, JsonNode score, String error) {
        tx.executeWithoutResult(t -> {
            long now = System.currentTimeMillis();
            if (db.update(
                            "UPDATE goodle_eval_runs SET completed_count=completed_count+1, updated_at=? WHERE tenant_id=? AND created_by=? AND id=? AND status='RUNNING'",
                            now,
                            tenant(),
                            actor(),
                            runId)
                    != 1) return;
            int count = db.update(
                    "UPDATE goodle_eval_run_items SET status=?,finished_at=?,observation_json=?,error_text=? WHERE tenant_id=? AND run_id=? AND id=? AND status='RUNNING'",
                    error == null ? "COMPLETED" : "ERROR",
                    now,
                    observation == null ? null : observation.toString(),
                    error,
                    tenant(),
                    runId,
                    itemId);
            require(count == 1, "用例状态已改变");
            if (score != null)
                db.update(
                        "INSERT INTO goodle_eval_scores (tenant_id,item_id,score_json,created_at) VALUES (?,?,?,?)",
                        tenant(),
                        itemId,
                        score.toString(),
                        now);
        });
    }
    // Executions never resume with reconstructed authorization. The original owner must explicitly retry.
    void expire() {
        long now = System.currentTimeMillis();
        var ids = db.query(
                "SELECT id FROM goodle_eval_runs WHERE tenant_id=? AND created_by=? AND status IN ('RUNNING','QUEUED') AND lease_until<?",
                (rs, n) -> rs.getString(1),
                tenant(),
                actor(),
                now);
        for (String id : ids)
            tx.executeWithoutResult(t -> {
                int n = db.update(
                        "UPDATE goodle_eval_runs SET status='FAILED',error_text=?,updated_at=? WHERE tenant_id=? AND created_by=? AND id=? AND status IN ('RUNNING','QUEUED') AND lease_until<?",
                        "执行租约过期，未自动重放。请核查已发生的调用后重试。",
                        now,
                        tenant(),
                        actor(),
                        id,
                        now);
                if (n == 1) stopItems(id, "ERROR", "执行中断");
            });
    }

    void stopItems(String runId, String status, String reason) {
        db.update(
                "UPDATE goodle_eval_run_items SET status=?,error_text=?,finished_at=? WHERE tenant_id=? AND run_id=? AND status IN ('QUEUED','RUNNING')",
                status,
                reason,
                System.currentTimeMillis(),
                tenant(),
                runId);
    }

    void finish(String runId, String status, JsonNode summary, String error) {
        db.update(
                "UPDATE goodle_eval_runs SET status=?,summary_json=?,error_text=?,updated_at=?,lease_until=0 WHERE tenant_id=? AND created_by=? AND id=?",
                status,
                summary.toString(),
                error,
                System.currentTimeMillis(),
                tenant(),
                actor(),
                runId);
    }

    void accept(String runId) {
        db.update(
                "UPDATE goodle_eval_runs SET baseline_by=?,baseline_at=? WHERE tenant_id=? AND created_by=? AND id=?",
                actor(),
                System.currentTimeMillis(),
                tenant(),
                actor(),
                runId);
    }

    void review(String itemId, int revision, String decision, String reason) {
        db.update(
                "INSERT INTO goodle_eval_reviews (id,tenant_id,item_id,revision,decision,reason,created_by,created_at) VALUES (?,?,?,?,?,?,?,?)",
                id(),
                tenant(),
                itemId,
                revision,
                decision,
                reason,
                actor(),
                System.currentTimeMillis());
    }

    List<JsonNode> items(Run run) {
        Map<String, ObjectNode> rows = new LinkedHashMap<>();
        db.query(
                """
            SELECT i.*,c.case_json,s.score_json FROM goodle_eval_run_items i
            JOIN goodle_eval_cases c ON c.tenant_id=i.tenant_id AND c.version_id=? AND c.case_key=i.case_key
            LEFT JOIN goodle_eval_scores s ON s.tenant_id=i.tenant_id AND s.item_id=i.id
            WHERE i.tenant_id=? AND i.run_id=? ORDER BY c.position_no,i.repeat_no
            """,
                (RowCallbackHandler) rs -> {
                    var item = object().put("id", rs.getString("id"))
                            .put("caseKey", rs.getString("case_key"))
                            .put("runId", run.id())
                            .put("status", rs.getString("status"))
                            .put("repeatNo", rs.getInt("repeat_no"))
                            .put("error", rs.getString("error_text"))
                            .put("sourceItemId", rs.getString("source_item_id"));
                    item.set("testCase", EvaluationPlan.mapCase(run.plan(), parse(rs.getString("case_json"))));
                    item.set("observation", parse(rs.getString("observation_json")));
                    item.set("score", parse(rs.getString("score_json")));
                    item.putArray("reviews");
                    rows.put(rs.getString("id"), item);
                },
                run.plan().path("versionId").asText(),
                tenant(),
                run.id());
        db.query(
                """
            SELECT v.* FROM goodle_eval_reviews v JOIN goodle_eval_run_items i ON i.id=v.item_id AND i.tenant_id=v.tenant_id
            WHERE v.tenant_id=? AND i.run_id=? ORDER BY v.revision
            """,
                (RowCallbackHandler) rs -> {
                    var item = rows.get(rs.getString("item_id"));
                    String decision = rs.getString("decision");
                    item.withArray("reviews")
                            .addObject()
                            .put("decision", decision)
                            .put("reason", rs.getString("reason"))
                            .put("author", rs.getString("created_by"))
                            .put("createdAt", iso(rs.getLong("created_at")));
                    if (!item.has("machineScore"))
                        item.set("machineScore", item.get("score").deepCopy());
                    ObjectNode score = (ObjectNode) item.get("score");
                    score.put("verdict", decision)
                            .put("passed", decision.equals("PASS"))
                            .put("reviewed", true);
                    if ("critical"
                            .equalsIgnoreCase(item.at("/testCase/severity").asText()))
                        score.put("critical", decision.equals("FAIL"));
                },
                tenant(),
                run.id());
        require(rows.size() == run.planned(), "实验记录不完整");
        return new ArrayList<>(rows.values());
    }
}
