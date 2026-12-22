package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.evaluation.scoring.EvaluationScoring;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Draft edits use optimistic locking. A version and every one of its cases commit together. */
public final class EvaluationSets {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final EvaluationScoring scoring;

    EvaluationSets(JdbcTemplate db, TransactionTemplate tx, EvaluationScoring scoring) {
        this.db = db;
        this.tx = tx;
        this.scoring = scoring;
    }

    public List<ObjectNode> list() {
        List<ObjectNode> sets = db.query(
                "SELECT id,name,description,revision,case_count,created_at,updated_at FROM goodle_eval_sets WHERE tenant_id=? AND created_by=? ORDER BY updated_at DESC,id",
                (rs, i) -> setRow(rs),
                tenant(),
                actor());
        Map<String, ObjectNode> byId = new HashMap<>();
        for (var s : sets) byId.put(s.path("id").asText(), s);
        db.query(
                "SELECT * FROM goodle_eval_set_versions WHERE tenant_id=? AND created_by=? ORDER BY version_no DESC",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    ObjectNode s = byId.get(rs.getString("set_id"));
                    if (s != null) s.withArray("versions").add(versionRow(rs));
                },
                tenant(),
                actor());
        return sets;
    }

    private static ObjectNode setRow(ResultSet rs) throws SQLException {
        var node = object().put("id", rs.getString("id"))
                .put("name", rs.getString("name"))
                .put("description", rs.getString("description"))
                .put("revision", rs.getInt("revision"))
                .put("caseCount", rs.getInt("case_count"))
                .put("createdAt", iso(rs.getLong("created_at")))
                .put("updatedAt", iso(rs.getLong("updated_at")));
        node.putArray("versions");
        return node;
    }

    private static ObjectNode versionRow(ResultSet rs) throws SQLException {
        return object().put("id", rs.getString("id"))
                .put("setId", rs.getString("set_id"))
                .put("version", rs.getInt("version_no"))
                .put("caseCount", rs.getInt("case_count"))
                .put("hash", rs.getString("content_hash"))
                .put("createdAt", iso(rs.getLong("created_at")));
    }

    public ObjectNode get(String setId) {
        ObjectNode set = db
                .query(
                        "SELECT * FROM goodle_eval_sets WHERE tenant_id=? AND created_by=? AND id=?",
                        (rs, i) -> setRow(rs).<ObjectNode>set("cases", JsonUtils.readTree(rs.getString("draft_json"))),
                        tenant(),
                        actor(),
                        setId)
                .stream()
                .findFirst()
                .orElseThrow(EvalData::missing);
        db.query(
                        "SELECT * FROM goodle_eval_set_versions WHERE tenant_id=? AND created_by=? AND set_id=? ORDER BY version_no DESC",
                        (rs, i) -> versionRow(rs),
                        tenant(),
                        actor(),
                        setId)
                .forEach(v -> set.withArray("versions").add(v));
        return set;
    }

    public ObjectNode version(String versionId) {
        ObjectNode v = db
                .query(
                        "SELECT * FROM goodle_eval_set_versions WHERE tenant_id=? AND created_by=? AND id=?",
                        (rs, i) -> versionRow(rs),
                        tenant(),
                        actor(),
                        versionId)
                .stream()
                .findFirst()
                .orElseThrow(EvalData::missing);
        var cases = v.putArray("cases");
        db.query(
                        "SELECT case_json FROM goodle_eval_cases WHERE tenant_id=? AND version_id=? ORDER BY position_no",
                        (rs, i) -> parse(rs.getString(1)),
                        tenant(),
                        versionId)
                .forEach(cases::add);
        require(v.path("hash").asText().equals(hash(cases)), "评测集快照不完整");
        return v;
    }

    public ObjectNode save(String setId, JsonNode request) {
        checkInput(request);
        String name = required(request, "name", 160),
                description = request.path("description").asText("");
        require(description.length() <= 4000, "说明长度不能超过 4000");
        JsonNode cases = request.path("cases");
        if (setId == null && cases.isMissingNode()) cases = array();
        validate(cases, false);
        long now = System.currentTimeMillis();
        if (setId == null) {
            setId = id();
            db.update(
                    "INSERT INTO goodle_eval_sets (id,tenant_id,created_by,name,description,revision,case_count,draft_json,created_at,updated_at) VALUES (?,?,?,?,?,1,?,?,?,?)",
                    setId,
                    tenant(),
                    actor(),
                    name,
                    description,
                    cases.size(),
                    cases.toString(),
                    now,
                    now);
        } else {
            changed(db.update(
                    "UPDATE goodle_eval_sets SET name=?,description=?,revision=revision+1,case_count=?,draft_json=?,updated_at=? WHERE tenant_id=? AND created_by=? AND id=? AND revision=?",
                    name,
                    description,
                    cases.size(),
                    cases.toString(),
                    now,
                    tenant(),
                    actor(),
                    setId,
                    revision(request)));
        }
        return get(setId);
    }

    public ObjectNode freeze(String setId, JsonNode request) {
        return tx.execute(t -> {
            long now = System.currentTimeMillis();
            changed(db.update(
                    "UPDATE goodle_eval_sets SET revision=revision+1,updated_at=? WHERE tenant_id=? AND created_by=? AND id=? AND revision=?",
                    now,
                    tenant(),
                    actor(),
                    setId,
                    revision(request)));
            ObjectNode set = get(setId);
            JsonNode cases = set.path("cases");
            validate(cases, true);
            String versionId = id(), digest = hash(cases);
            JsonNode versions = set.path("versions");
            require(!digest.equals(versions.path(0).path("hash").asText()), "草稿与最新版本相同");
            db.update(
                    "INSERT INTO goodle_eval_set_versions (id,tenant_id,created_by,set_id,version_no,case_count,content_hash,created_at) VALUES (?,?,?,?,?,?,?,?)",
                    versionId,
                    tenant(),
                    actor(),
                    setId,
                    versions.size() + 1,
                    cases.size(),
                    digest,
                    now);
            List<Object[]> rows = new ArrayList<>();
            for (JsonNode c : cases)
                rows.add(new Object[] {tenant(), versionId, c.path("caseKey").asText(), rows.size(), c.toString()});
            db.batchUpdate(
                    "INSERT INTO goodle_eval_cases (tenant_id,version_id,case_key,position_no,case_json) VALUES (?,?,?,?,?)",
                    rows);
            return get(setId);
        });
    }
    /** Append to a draft. Legacy retrieval citations were observations and never become ground truth. */
    public ObjectNode append(String setId, JsonNode body) {
        ObjectNode set = get(setId);
        require(revision(body) == set.path("revision").asInt(), "草稿已更新，请刷新");
        JsonNode rows = body.path("cases");
        if (body.hasNonNull("jsonl")) {
            var lines = array();
            int line = 0;
            for (String row : body.get("jsonl").asText().lines().toList()) {
                line++;
                if (!row.isBlank())
                    try {
                        lines.add(JsonUtils.readTree(row));
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException("第 " + line + " 行 JSON 无效");
                    }
            }
            rows = lines;
        }
        require(rows.isArray() && !rows.isEmpty(), "请提供用例列表或 JSONL");
        for (var c : rows) {
            if (c.has("caseKey") || !c.has("query")) set.withArray("cases").add(c);
            else {
                var converted = set.withArray("cases").addObject().put("caseKey", required(c, "id", 160));
                converted.putObject("input").put("query", required(c, "query", 16000));
                converted
                        .putObject("expected")
                        .putObject("retrieval")
                        .put("mode", c.path("noAnswerExpected").asBoolean() ? "UNANSWERABLE" : "ANSWERABLE")
                        .set("evidenceIds", c.hasNonNull("relevantSegmentIds") ? c.get("relevantSegmentIds") : array());
            }
        }
        return save(setId, set);
    }

    private static int revision(JsonNode body) {
        require(body.hasNonNull("revision"), "请提供草稿 revision");
        return number(body, "revision", -1, 1, Integer.MAX_VALUE);
    }

    private static void changed(int count) {
        require(count == 1, "草稿已更新或无法访问，请刷新后重试");
    }

    private void validate(JsonNode cases, boolean freeze) {
        require(cases.isArray() && cases.size() <= 2000 && (!freeze || !cases.isEmpty()), "评测集最多 2000 条，冻结时不能为空");
        Set<String> seen = new HashSet<>();
        int row = 0;
        for (var c : cases) {
            row++;
            try {
                String k = required(c, "caseKey", 160);
                require(k.equals(c.get("caseKey").textValue()) && seen.add(k), "caseKey 重复或包含首尾空格");
                require(c.path("input").isObject(), "input 应为对象");
                if (freeze) scoring.validate(c);
            } catch (IllegalArgumentException error) {
                throw new IllegalArgumentException("第 " + row + " 行 · " + error.getMessage());
            }
        }
    }
}
