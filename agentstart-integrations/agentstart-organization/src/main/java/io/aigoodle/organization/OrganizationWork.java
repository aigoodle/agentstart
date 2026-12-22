package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.engine.OrganizationTaskContract;
import io.aigoodle.workflow.service.OrganizationTaskBridge;
import io.aigoodle.workflow.service.PersistentWorkflowRunner;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;

/** One work item per wait. All state transitions, receipts and notifications join the same database transaction. */
public class OrganizationWork implements OrganizationTaskBridge {
    private final OrganizationStore store;
    private final JdbcTemplate db;
    private final OrganizationDirectory directory;
    private final OrganizationMessages messages;
    private final OrganizationAgentService agents;
    private final Supplier<PersistentWorkflowRunner> runner;
    private static final BeanPropertyRowMapper<WorkItem> MAPPER = BeanPropertyRowMapper.newInstance(WorkItem.class);

    OrganizationWork(
            OrganizationStore store,
            OrganizationDirectory directory,
            OrganizationMessages messages,
            OrganizationAgentService agents,
            Supplier<PersistentWorkflowRunner> runner) {
        this.store = store;
        this.db = store.db;
        this.directory = directory;
        this.messages = messages;
        this.agents = agents;
        this.runner = runner;
    }

    @Override
    public CurrentUser executionUser(String tenant, String user) {
        return directory.executionUser(tenant, user);
    }

    @Override
    public void validate(String tenant, Map<String, Object> data) {
        var assignment = object(data, "assignment");
        var target = id(assignment, "userId");
        if ("USER".equals(assignment.get("mode")) && !blank(target) && !target.contains("{{"))
            directory.require(tenant, target);
        if ("ROLE".equals(assignment.get("mode"))) required(assignment, "roleId", 128);
    }

    @Override
    public void create(Request req) {
        String t = req.tenantId(), u = req.requesterUserId();
        if (blank(u) || blank(t)) throw denied();
        var data = new LinkedHashMap<>(req.data());
        var inputs = object(data, "inputs");
        String content =
                inputs.size() == 1 && inputs.get("description") instanceof String s ? s : JsonUtils.toJson(inputs);
        data.put("description", content);
        String c = id(object(data, "delivery"), "conversationId");
        data.remove("messageId");
        data.remove("parentId");
        data.remove("conversationId");
        if (c != null) {
            data.put("conversationId", c);
            db
                    .queryForList(
                            """
                SELECT message_id FROM org_flow_launch WHERE tenant_id=? AND run_id=?
                AND requester_user_id=? AND conversation_id=?
                """,
                            String.class,
                            t,
                            req.runId(),
                            u,
                            c)
                    .stream()
                    .findFirst()
                    .ifPresent(m -> data.put("messageId", m));
        }
        var w = prepare(t, u, req.workItemId(), data);
        w.runId = req.runId();
        w.nodeId = req.nodeId();
        w.waitId = req.waitId();
        w.dueAt = req.expiresAt().toEpochMilli();
        w.resultSchema = JsonUtils.toJson(object(data, "resultSchema"));
        // A directory lookup or model call may block. Resolve after the checkpoint and job commit.
        insert(w);
        store.enqueue(t, "ASSIGN", u, w.id, w.version, Map.of());
    }

    @Override
    public void close(String t, String run, String node, String wait, String status) {
        if (!Set.of("EXPIRED", "CANCELLED").contains(status)) throw bad("无效的结束状态");
        var list = db.query(
                "SELECT * FROM org_work_item WHERE tenant_id=? AND run_id=? AND node_id=? AND wait_id=? FOR UPDATE",
                MAPPER,
                t,
                run,
                node,
                wait);
        for (var w : list)
            if (!w.closed()) {
                w.status = status;
                save(w, status, "system", "系统", "工作流已停止等待");
            }
    }

    private static Long deadline(Map<String, Object> body, String key, long start) {
        if (body.get(key) == null) return null;
        long seconds = number(body, key);
        if (seconds > 315360000L) throw bad("截止时间过长");
        return seconds == 0 ? null : start + 1000 * seconds;
    }

    private WorkItem prepare(String t, String u, String key, Map<String, Object> data) {
        var w = new WorkItem();
        w.tenantId = t;
        w.id = key;
        w.requesterUserId = u;
        w.title = required(data, "title", 200);
        w.description = Objects.toString(field(data, "description", 32000), "");
        w.taskType = required(data, "taskType", 96);
        w.assignmentJson = JsonUtils.toJson(object(data, "assignment"));
        w.executionMode = required(object(data, "execution"), "mode", 24);
        if (!Set.of("HUMAN_ONLY", "DRAFT_CONFIRM", "AUTO_LIMITED").contains(w.executionMode)) throw bad("无效的执行模式");
        w.parentId = id(data, "parentId");
        w.conversationId = id(data, "conversationId");
        w.messageId = id(data, "messageId");
        if (w.messageId != null && w.conversationId == null) throw bad("缺少来源会话");
        if (w.conversationId != null) messages.source(t, u, w.conversationId, w.messageId);
        if (w.parentId != null) {
            var parent = load(t, w.parentId, true);
            if (parent.closed() || parent.parentId != null || !visible(parent, u)) throw denied();
            if (db.queryForObject(
                            "SELECT count(*) FROM org_work_item WHERE tenant_id=? AND parent_id=?",
                            Integer.class,
                            t,
                            w.parentId)
                    >= 20) throw bad("同一任务至多创建 20 项子任务");
        }
        w.status = "UNASSIGNED";
        w.createdAt = now();
        w.updatedAt = w.createdAt;
        w.assignmentRevision = 1;
        w.version = 1;
        w.dueAt = deadline(data, "timeoutSeconds", w.createdAt);
        w.remindAt = deadline(data, "remindAfterSeconds", w.createdAt);
        w.escalateAt = deadline(data, "escalateAfterSeconds", w.createdAt);
        long end = w.dueAt == null ? Long.MAX_VALUE : w.dueAt;
        if (w.remindAt != null && w.remindAt >= end
                || w.escalateAt != null && (w.escalateAt >= end || w.remindAt != null && w.escalateAt <= w.remindAt))
            throw bad("请按提醒、升级、截止的先后顺序配置时间");
        return w;
    }

    private void insert(WorkItem w) {
        db.update(
                """
            INSERT INTO org_work_item(tenant_id,id,requester_user_id,assignee_user_id,status,title,description,task_type,
            assignment_json,execution_mode,result_schema,conversation_id,message_id,parent_id,run_id,node_id,wait_id,
            version,assignment_revision,created_at,updated_at,due_at,remind_at,escalate_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
                w.tenantId,
                w.id,
                w.requesterUserId,
                w.assigneeUserId,
                w.status,
                w.title,
                w.description,
                w.taskType,
                w.assignmentJson,
                w.executionMode,
                w.resultSchema,
                w.conversationId,
                w.messageId,
                w.parentId,
                w.runId,
                w.nodeId,
                w.waitId,
                w.version,
                w.assignmentRevision,
                w.createdAt,
                w.updatedAt,
                w.dueAt,
                w.remindAt,
                w.escalateAt);
        messages.card(w.tenantId, w.conversationId, w.id);
        event(
                w,
                "CREATE",
                w.requesterUserId,
                w.runId == null ? directory.label(w.tenantId, w.requesterUserId) : "工作流",
                w.assigneeUserId == null ? "等待指派" : "已指派给 " + directory.label(w.tenantId, w.assigneeUserId));
    }

    public Map<String, Object> create(String t, String u, Map<String, Object> data) {
        String client = required(data, "clientRequestId", 128);
        // Real model routing is opt-in in preview. Creating a task never repeats a paid preview.
        var args = new LinkedHashMap<>(data);
        var assignment = new LinkedHashMap<>(object(data, "assignment"));
        assignment.put("useLlm", false);
        args.put("assignment", assignment);
        return store.tx.execute(tx -> {
            var request = store.reserve(t, u, "work", client, data, uid());
            if (!request.duplicate()) {
                var w = prepare(t, u, request.resource(), data);
                String target = agents.resolve(t, u, args);
                if (target == null && "USER".equals(assignment.get("mode"))) throw bad("请选择在职成员");
                assign(w, target);
                insert(w);
                schedule(w);
            }
            return detail(t, u, request.resource());
        });
    }

    String resolve(WorkItem w) {
        var rules = JsonUtils.parseMap(w.assignmentJson);
        var args = fields("title", w.title, "taskType", w.taskType, "assignment", rules);
        if (Boolean.TRUE.equals(rules.get("useLlm")))
            return (String) agents.preview(w.tenantId, w.requesterUserId, args).get("recommendedUserId");
        return agents.resolve(w.tenantId, w.requesterUserId, args);
    }

    boolean eligible(WorkItem w, String target) {
        var member = directory.member(w.tenantId, target).orElse(null);
        if (member == null) return false;
        var rule = JsonUtils.parseMap(w.assignmentJson);
        String role = id(rule, "roleId"), dept = id(rule, "departmentId");
        if (!blank(role) && !member.roleIds().contains(role)) return false;
        if ("DEPARTMENT_LEADER".equals(rule.get("mode"))) {
            String current = blank(dept)
                    ? directory.leader(w.tenantId, w.requesterUserId)
                    : directory.departmentLeader(w.tenantId, dept);
            return target.equals(current);
        }
        return blank(dept) || member.departmentIds().contains(dept) || dept.equals(member.primaryDepartmentId());
    }

    private boolean visible(WorkItem w, String user) {
        if (user.equals(w.requesterUserId)) return true;
        if (user.equals(w.assigneeUserId)) return eligible(w, user);
        return user.equals(w.supervisorId) && user.equals(supervisor(w));
    }

    private String supervisor(WorkItem w) {
        return directory.leader(w.tenantId, w.assigneeUserId == null ? w.requesterUserId : w.assigneeUserId);
    }

    private void assign(WorkItem w, String target) {
        if (target != null && !eligible(w, target)) throw denied();
        w.assigneeUserId = target;
        w.agentRunId = null;
        w.resultJson = null;
        w.supervisorId = null;
        w.status = target == null ? "UNASSIGNED" : "ASSIGNED";
    }

    void dispatch(WorkItem w, String target) {
        assign(w, target);
        save(
                w,
                "ASSIGN",
                "system",
                "组织调度",
                target == null ? "暂时没有合适人选，请手动指派" : "已指派给 " + directory.label(w.tenantId, target));
        schedule(w);
    }

    private void schedule(WorkItem w) {
        if (w.assigneeUserId == null) return;
        if ("HUMAN_ONLY".equals(w.executionMode)) return;
        long version =
                OrganizationAgentPolicy.read(db, w.tenantId, w.assigneeUserId).version();
        var mode = agents.mode(w.tenantId, w.assigneeUserId, w.executionMode, w.taskType);
        if ("HUMAN_ONLY".equals(mode)) return;
        w.status = "IN_PROGRESS";
        save(w, "DELEGATE", "system", "组织调度", "已委托个人智能体处理");
        store.enqueue(
                w.tenantId,
                "EXECUTE",
                w.assigneeUserId,
                w.id,
                w.version,
                fields("mode", mode, "policyVersion", version));
    }

    private void event(WorkItem w, String action, String actor, String name, String text) {
        db.update(
                """
            INSERT INTO org_work_event(tenant_id,work_item_id,version,action,actor_id,actor_name,description,assignment_revision,assignee_user_id,created_at)
            VALUES(?,?,?,?,?,?,?,?,?,?)
            """,
                w.tenantId,
                w.id,
                w.version,
                action,
                actor,
                name,
                text,
                w.assignmentRevision,
                w.assigneeUserId,
                w.updatedAt);
        var recipients = new ArrayList<>(Arrays.asList(w.requesterUserId, w.assigneeUserId, w.supervisorId));
        if (w.conversationId != null) recipients.addAll(messages.members(w.tenantId, w.conversationId));
        store.notify(w.tenantId, recipients, "WORK", w.id);
    }

    private void save(WorkItem w, String action, String actor, String label, String text) {
        w.updatedAt = now();
        if (db.update(
                        """
            UPDATE org_work_item SET assignee_user_id=?,supervisor_id=?,status=?,execution_mode=?,assignment_revision=?,
            result_json=?,agent_run_id=?,updated_at=?,accepted_at=?,remind_at=?,escalate_at=?,version=version+1
            WHERE tenant_id=? AND id=? AND version=?
            """,
                        w.assigneeUserId,
                        w.supervisorId,
                        w.status,
                        w.executionMode,
                        w.assignmentRevision,
                        w.resultJson,
                        w.agentRunId,
                        w.updatedAt,
                        w.acceptedAt,
                        w.remindAt,
                        w.escalateAt,
                        w.tenantId,
                        w.id,
                        w.version)
                != 1) throw conflict();
        w.version++;
        event(w, action, actor, label, text);
    }

    WorkItem load(String t, String work, boolean lock) {
        return db
                .query(
                        "SELECT * FROM org_work_item WHERE tenant_id=? AND id=?" + (lock ? " FOR UPDATE" : ""),
                        MAPPER,
                        t,
                        work)
                .stream()
                .findFirst()
                .orElseThrow(OrganizationSupport::missing);
    }

    private Map<String, Object> view(WorkItem w, String u) {
        if (!visible(w, u)) throw missing();
        return view(w, u, directory.labels(w.tenantId, Arrays.asList(w.assigneeUserId, w.requesterUserId)));
    }

    private Map<String, Object> view(WorkItem w, String u, Map<String, String> names) {
        return fields(
                "id",
                w.id,
                "title",
                w.title,
                "description",
                w.description,
                "taskType",
                w.taskType,
                "conversationId",
                w.conversationId,
                "messageId",
                w.messageId,
                "parentId",
                w.parentId,
                "assigneeUserId",
                w.assigneeUserId,
                "requesterUserId",
                w.requesterUserId,
                "assigneeName",
                names.get(w.assigneeUserId),
                "requesterName",
                names.get(w.requesterUserId),
                "runId",
                w.runId,
                "nodeId",
                w.nodeId,
                "agentRunId",
                w.agentRunId,
                "status",
                w.status,
                "executionMode",
                w.executionMode,
                "version",
                w.version,
                "assignmentRevision",
                w.assignmentRevision,
                "createdAt",
                iso(w.createdAt),
                "updatedAt",
                iso(w.updatedAt),
                "dueAt",
                iso(w.dueAt),
                "supervisorId",
                w.supervisorId,
                "allowedActions",
                actions(w, u),
                "result",
                w.resultJson == null ? null : JsonUtils.parseMap(w.resultJson),
                "resultSchema",
                w.resultSchema == null ? null : JsonUtils.parseMap(w.resultSchema),
                "acceptedAt",
                iso(w.acceptedAt));
    }

    private List<String> actions(WorkItem w, String u) {
        var actions = w.actions(u);
        if (u.equals(w.assigneeUserId) && !eligible(w, u))
            actions.removeIf(a -> !a.equals("REASSIGN") && !a.equals("CANCEL"));
        return actions;
    }

    public List<Map<String, Object>> list(String t, String u, String view) {
        var rows = db
                .query(
                        "SELECT * FROM org_work_item WHERE tenant_id=? AND (requester_user_id=? OR assignee_user_id=? OR supervisor_id=?) ORDER BY updated_at DESC,id",
                        MAPPER,
                        t,
                        u,
                        u,
                        u)
                .stream()
                .filter(w -> switch (view) {
                    case "mine" -> u.equals(w.requesterUserId);
                    case "closed" -> w.closed();
                    case "inbox" -> !w.closed()
                            && (u.equals(w.assigneeUserId) || u.equals(w.supervisorId) || w.assigneeUserId == null);
                    case "all" -> true;
                    default -> throw bad("未知筛选条件");
                })
                .filter(w -> visible(w, u))
                .toList();
        Set<String> ids = new HashSet<>();
        for (var w : rows) {
            ids.add(w.assigneeUserId);
            ids.add(w.requesterUserId);
        }
        var names = directory.labels(t, ids);
        return rows.stream().map(w -> view(w, u, names)).toList();
    }

    public Map<String, Object> detail(String t, String u, String key) {
        var w = load(t, key, false);
        var result = view(w, u);
        var events = db.query(
                """
            SELECT CAST(version AS VARCHAR) AS event_id, action,actor_id,actor_name,description,created_at,version
              FROM org_work_event WHERE tenant_id=? AND work_item_id=?
            UNION ALL
            SELECT kind,kind,'system','系统',description,created_at,0
              FROM org_work_notice WHERE tenant_id=? AND work_item_id=?
            ORDER BY created_at,version
            """,
                (rs, index) -> fields(
                        "id",
                        key + "-" + rs.getString("event_id"),
                        "action",
                        rs.getString("action"),
                        "actorName",
                        rs.getString("actor_name"),
                        "actorId",
                        rs.getString("actor_id"),
                        "text",
                        rs.getString("description"),
                        "createdAt",
                        iso(rs.getLong("created_at"))),
                t,
                key,
                t,
                key);
        result.put("events", events);
        if (w.mayDraft(u) && eligible(w, u)) result.put("draft", draft(w));
        return result;
    }

    private String draft(WorkItem w) {
        return db
                .queryForList(
                        "SELECT draft FROM org_work_draft WHERE tenant_id=? AND work_item_id=? AND user_id=? AND assignment_revision=?",
                        String.class,
                        w.tenantId,
                        w.id,
                        w.assigneeUserId,
                        w.assignmentRevision)
                .stream()
                .findFirst()
                .orElse("");
    }

    private void draft(WorkItem w, String content) {
        db.update(
                "DELETE FROM org_work_draft WHERE tenant_id=? AND work_item_id=? AND user_id=? AND assignment_revision=?",
                w.tenantId,
                w.id,
                w.assigneeUserId,
                w.assignmentRevision);
        db.update(
                "INSERT INTO org_work_draft(tenant_id,work_item_id,user_id,assignment_revision,draft,updated_at) VALUES(?,?,?,?,?,?)",
                w.tenantId,
                w.id,
                w.assigneeUserId,
                w.assignmentRevision,
                content,
                now());
    }

    public Map<String, Object> draft(String t, String u, String key, Map<String, Object> data) {
        return store.tx.execute(tx -> {
            var w = load(t, key, true);
            if (!w.mayDraft(u) || !eligible(w, u)) throw denied();
            w.check(data);
            draft(w, Objects.toString(field(data, "draft", 64000), ""));
            return detail(t, u, key);
        });
    }

    public Map<String, Object> act(String t, String u, String key, Map<String, Object> data) {
        String action = required(data, "action", 32);
        String reason = Objects.toString(field(data, "reason", 4000), "");
        return store.tx.execute(tx -> {
            var w = load(t, key, true);
            if (!visible(w, u)) throw missing();
            var request = store.reserve(t, u, "work:" + key, required(data, "clientRequestId", 128), data, key);
            if (request.duplicate()) return detail(t, u, key);
            w.check(data);
            if (!actions(w, u).contains(action)) throw denied();
            String label = directory.label(t, u);
            switch (action) {
                case "REASSIGN" -> {
                    String old = w.assigneeUserId;
                    String next = required(data, "assigneeUserId", 128);
                    if (next.equals(old)) throw bad("请选择其他成员");
                    w.assignmentRevision++;
                    assign(w, next);
                    if (old != null) store.notify(t, List.of(old), "WORK", w.id);
                    save(w, action, u, label, "转派给 " + directory.label(t, next) + " " + reason);
                    schedule(w);
                }
                case "CLAIM", "TAKEOVER" -> {
                    w.status = "IN_PROGRESS";
                    w.executionMode = "HUMAN_ONLY";
                    w.agentRunId = null;
                    save(w, action, u, label, action.equals("CLAIM") ? "已接单" : "本人已接管");
                }
                case "RETRY", "RETURN" -> {
                    if ("RETURN".equals(action) && reason.isBlank()) throw bad("请填写补充要求");
                    w.status = "ASSIGNED";
                    w.agentRunId = null;
                    save(w, action, u, label, reason);
                    schedule(w);
                }
                case "SUBMIT", "CONFIRM" -> {
                    var result = object(data, "result");
                    if (result.isEmpty()) result = asResult(w, draft(w));
                    complete(w, result, null, u, label, action);
                }
                case "REJECT" -> {
                    if (reason.isBlank()) throw bad("请填写拒绝原因");
                    complete(w, null, reason, u, label, action);
                }
                case "CANCEL" -> {
                    w.status = "CANCELLED";
                    save(w, action, u, label, reason);
                }
                case "ACCEPT" -> {
                    w.acceptedAt = now();
                    String contribution = w.agentRunId == null
                            ? "HUMAN"
                            : db.queryForObject(
                                                    "SELECT count(*) FROM org_work_event WHERE tenant_id=? AND work_item_id=? AND action='AUTO_COMPLETE'",
                                                    Integer.class,
                                                    t,
                                                    w.id)
                                            > 0
                                    ? "AGENT"
                                    : "HUMAN_REVIEW";
                    agents.accepted(t, w.assigneeUserId, w.id, w.taskType, contribution, w.agentRunId);
                    save(w, action, u, label, "已验收 " + reason);
                }
                default -> throw bad("不支持的任务操作");
            }
            return detail(t, u, key);
        });
    }

    private Map<String, Object> asResult(WorkItem w, String draft) {
        if (blank(draft)) throw bad("请填写交付内容");
        if (w.resultSchema == null) return fields("text", draft);
        return JsonUtils.parseMap(draft);
    }

    private void complete(
            WorkItem w, Map<String, Object> result, String reason, String actor, String name, String action) {
        if (w.expired() || w.closed()) throw conflict();
        if (!eligible(w, w.assigneeUserId)) throw denied();
        boolean reject = reason != null;
        if (!reject) {
            if (w.resultSchema != null)
                OrganizationTaskContract.validateResult(JsonUtils.parseMap(w.resultSchema), result);
            else required(result, "text", 64000);
            w.resultJson = JsonUtils.toJson(result);
            if (w.resultJson.length() > 65536) throw bad("交付内容超过限制");
        }
        w.status = reject ? "REJECTED" : "COMPLETED";
        save(w, action, actor, name, reject ? reason : "已提交交付结果");
        if (w.runId != null) {
            var outputs = fields(
                    "workItemId",
                    w.id,
                    "outcome",
                    reject ? "REJECTED" : "SUBMITTED",
                    "assigneeUserId",
                    w.assigneeUserId,
                    "executedBy",
                    w.agentRunId != null && !reject ? "agent:" + w.agentRunId : actor,
                    "reviewedBy",
                    "CONFIRM".equals(action) ? actor : null,
                    "result",
                    result,
                    "reason",
                    reason);
            runner.get()
                    .acceptOrganizationTask(
                            w.tenantId, w.runId, w.nodeId, w.waitId, w.id, w.assignmentRevision, actor, outputs);
        }
    }

    String executionInput(WorkItem w) {
        if ("math.calculate".equals(w.taskType) && "AUTO_LIMITED".equals(w.executionMode)) return w.description;
        var parts = new ArrayList<String>();
        parts.add(w.description);
        if (w.resultSchema != null) parts.add("按以下 JSON Schema 仅输出 JSON 对象 " + w.resultSchema);
        var notes = db.queryForList(
                """
            SELECT description FROM org_work_event WHERE tenant_id=? AND work_item_id=? AND assignment_revision=?
            AND action='RETURN' ORDER BY version DESC LIMIT 1
            """,
                String.class,
                w.tenantId,
                w.id,
                w.assignmentRevision);
        if (!notes.isEmpty()) parts.add("本人补充要求 " + notes.getFirst());
        return String.join(System.lineSeparator(), parts);
    }

    void receive(WorkItem w, OrganizationAgentService.Result result) {
        if (!w.agentWorking()
                || w.expired()
                || blank(result.text())
                || result.text().length() > 64000) throw conflict();
        if (!eligible(w, w.assigneeUserId)) throw denied();
        agents.checkCurrent(w.tenantId, w.assigneeUserId, result.policyVersion());
        w.agentRunId = result.runId();
        String name = directory.label(w.tenantId, w.assigneeUserId) + "的智能体";
        String actor = "agent:" + result.runId();
        draft(w, result.text());
        if (result.autoComplete()
                && "AUTO_LIMITED".equals(w.executionMode)
                && (w.taskType.equals("math.calculate")
                        || w.taskType.equals("work.summary") && w.assigneeUserId.equals(w.requesterUserId))) {
            complete(w, fields("text", result.text()), null, actor, name, "AUTO_COMPLETE");
        } else {
            w.status = "WAITING_REVIEW";
            save(w, "DRAFT_READY", actor, name, "已准备草稿，等待本人确认");
        }
    }

    void failed(WorkItem w) {
        if (w.closed()) return;
        w.status = w.assigneeUserId == null ? "UNASSIGNED" : "NEEDS_ATTENTION";
        save(w, "ATTENTION", "system", "组织调度", w.assigneeUserId == null ? "指派失败，请手动安排" : "代办未能完成，请本人检查授权或手动处理");
    }

    void withdraw(WorkItem w) {
        String previous = w.assigneeUserId;
        w.assignmentRevision++;
        assign(w, null);
        w.supervisorId = supervisor(w);
        save(w, "WITHDRAW", "system", "组织调度", "原责任人已停用或岗位发生变化，请重新指派");
        store.notify(w.tenantId, List.of(previous), "WORK", w.id);
    }
    // Walk the open queue in bounded batches, without holding database locks while
    // querying the external directory for members whose permissions haven't changed.
    private String checkedTenant = "", checkedId = "";

    synchronized void reconcile() {
        var batch = db.query(
                """
            SELECT * FROM org_work_item WHERE status NOT IN ('COMPLETED','EXPIRED','CANCELLED','REJECTED')
            AND assignee_user_id IS NOT NULL AND (tenant_id>? OR (tenant_id=? AND id>?))
            ORDER BY tenant_id,id LIMIT 100
            """,
                MAPPER,
                checkedTenant,
                checkedTenant,
                checkedId);
        for (var item : batch) {
            checkedTenant = item.tenantId;
            checkedId = item.id;
            if (eligible(item, item.assigneeUserId)) continue;
            store.tx.executeWithoutResult(tx -> {
                var w = load(item.tenantId, item.id, true);
                if (w.version == item.version && !w.closed() && !w.expired() && !eligible(w, w.assigneeUserId))
                    withdraw(w);
            });
        }
        if (batch.size() < 100) {
            checkedTenant = "";
            checkedId = "";
        }
    }

    private void notice(WorkItem w, String kind, String text) {
        db.update(
                "INSERT INTO org_work_notice(tenant_id,work_item_id,kind,description,created_at) VALUES(?,?,?,?,?)",
                w.tenantId,
                w.id,
                kind,
                text,
                now());
        store.notify(w.tenantId, Arrays.asList(w.requesterUserId, w.assigneeUserId, w.supervisorId), kind, w.id);
    }

    void deadlines() {
        long at = now();
        var rows = db.queryForList(
                """
            SELECT tenant_id,id FROM org_work_item WHERE status NOT IN ('COMPLETED','EXPIRED','CANCELLED','REJECTED')
            AND ((due_at<=? AND run_id IS NULL) OR remind_at<=? OR escalate_at<=?) ORDER BY updated_at LIMIT 100
            """,
                at,
                at,
                at);
        for (var r : rows)
            store.tx.executeWithoutResult(tx -> {
                var w = load((String) r.get("tenant_id"), (String) r.get("id"), true);
                if (w.closed()) return;
                if (w.expired() && w.runId == null) {
                    w.status = "EXPIRED";
                    save(w, "EXPIRED", "system", "系统", "任务已过期");
                    return;
                }
                boolean remind = w.remindAt != null && w.remindAt <= at;
                boolean escalate = w.escalateAt != null && w.escalateAt <= at;
                if (!remind && !escalate) return;
                if (remind) w.remindAt = null;
                if (escalate) {
                    w.escalateAt = null;
                    w.supervisorId = supervisor(w);
                }
                // A reminder is not a new assignment. Do not invalidate a running agent's version.
                db.update(
                        "UPDATE org_work_item SET remind_at=?,escalate_at=?,supervisor_id=?,updated_at=? WHERE tenant_id=? AND id=?",
                        w.remindAt,
                        w.escalateAt,
                        w.supervisorId,
                        at,
                        w.tenantId,
                        w.id);
                if (remind) notice(w, "REMINDER", "已提醒处理任务");
                if (escalate) notice(w, "ESCALATED", w.supervisorId == null ? "未找到主管，已通知发起人" : "已升级至部门主管");
            });
    }
}
