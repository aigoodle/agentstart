package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** A durable per-person mailbox. Never retry a model call whose outcome was lost. */
public class OrganizationWorker {
    private static final org.slf4j.Logger log = LoggerFactory.getLogger(OrganizationWorker.class);
    private final OrganizationStore store;
    private final JdbcTemplate db;
    private final OrganizationDirectory directory;
    private final OrganizationMessages messages;
    private final OrganizationWork work;
    private final OrganizationAgentService agents;
    private final Semaphore slots = new Semaphore(8);

    private record Job(
            String tenant,
            String id,
            String kind,
            String user,
            String resource,
            long version,
            Map<String, Object> data,
            String lease,
            boolean abandoned) {}

    OrganizationWorker(
            OrganizationStore store,
            OrganizationDirectory directory,
            OrganizationMessages messages,
            OrganizationWork work,
            OrganizationAgentService agents) {
        this.store = store;
        this.db = store.db;
        this.directory = directory;
        this.messages = messages;
        this.work = work;
        this.agents = agents;
    }

    @Scheduled(fixedDelayString = "${spring-agent.organization.poll-ms:1000}")
    public void drain() {
        while (slots.tryAcquire()) {
            boolean started = false;
            try {
                var job = claim();
                if (job == null) return;
                Thread.startVirtualThread(() -> {
                    try {
                        process(job);
                    } finally {
                        slots.release();
                    }
                });
                started = true;
            } finally {
                if (!started) slots.release();
            }
        }
    }

    @Scheduled(fixedDelayString = "${spring-agent.organization.deadlines-ms:15000}")
    public void due() {
        work.deadlines();
    }

    @Scheduled(fixedDelayString = "${spring-agent.organization.directory-check-ms:30000}")
    public void reconcile() {
        work.reconcile();
    }

    public boolean runOne() {
        var job = claim();
        if (job == null) return false;
        process(job);
        return true;
    }

    private Job claim() {
        long at = now();
        var candidates = db.query(
                """
            SELECT q.* FROM org_job q LEFT JOIN org_worker w ON q.tenant_id=w.tenant_id AND q.user_id=w.user_id
            WHERE q.available_at<=? AND (q.lease_until IS NULL OR q.lease_until<?)
            AND (w.lease_until IS NULL OR w.lease_until<?)
            ORDER BY row_number() OVER (PARTITION BY q.tenant_id ORDER BY q.available_at,q.id), q.available_at,q.id LIMIT 24
            """,
                (rs, i) -> new Job(
                        rs.getString("tenant_id"),
                        rs.getString("id"),
                        rs.getString("kind"),
                        rs.getString("user_id"),
                        rs.getString("resource_id"),
                        rs.getLong("expected_version"),
                        JsonUtils.parseMap(rs.getString("payload")),
                        uid(),
                        rs.getString("lease_id") != null),
                at,
                at,
                at);
        for (var j : candidates) {
            boolean claimed = Boolean.TRUE.equals(store.tx.execute(tx -> {
                db.update(
                        "INSERT INTO org_worker(tenant_id,user_id) VALUES(?,?) ON CONFLICT DO NOTHING",
                        j.tenant,
                        j.user);
                long until = at + 120000;
                if (db.update(
                                "UPDATE org_worker SET lease_id=?,lease_until=? WHERE tenant_id=? AND user_id=? AND (lease_until IS NULL OR lease_until<?)",
                                j.lease,
                                until,
                                j.tenant,
                                j.user,
                                at)
                        != 1) return false;
                if (db.update(
                                "UPDATE org_job SET lease_id=?,lease_until=? WHERE tenant_id=? AND id=? AND (lease_until IS NULL OR lease_until<?)",
                                j.lease,
                                until,
                                j.tenant,
                                j.id,
                                at)
                        != 1) {
                    tx.setRollbackOnly();
                    return false;
                }
                if (j.kind.equals("EXECUTE") && !j.abandoned)
                    db.update(
                            "INSERT INTO org_work_attempt(tenant_id,id,work_item_id,assignee_user_id,expected_version,status,started_at) VALUES(?,?,?,?,?,'RUNNING',?)",
                            j.tenant,
                            j.id,
                            j.resource,
                            j.user,
                            j.version,
                            at);
                return true;
            }));
            if (claimed) return j;
        }
        return null;
    }

    private boolean active(Job j) {
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM org_job WHERE tenant_id=? AND id=? AND lease_id=? AND lease_until>?",
                        Integer.class,
                        j.tenant,
                        j.id,
                        j.lease,
                        now())
                != 1) return false;
        if (j.kind.equals("CHAT"))
            return messages.validChat(j.tenant, j.resource, j.user, id(j.data, "sender"), id(j.data, "message"));
        var w = work.load(j.tenant, j.resource, false);
        return !w.closed()
                && !w.expired()
                && j.version == w.version
                && (j.kind.equals("ASSIGN") || j.user.equals(w.assigneeUserId) && w.agentWorking());
    }

    private boolean authorized(Job j) {
        if (!active(j)) return false;
        if (j.kind.equals("ASSIGN")) return true;
        var policy = OrganizationAgentPolicy.read(db, j.tenant, j.user);
        if (!(j.data.get("policyVersion") instanceof Number version)
                || version.longValue() != policy.version()
                || !policy.enabled()) return false;
        if (j.kind.equals("CHAT"))
            return policy.publicChat()
                    && directory.member(j.tenant, id(j.data, "sender")).isPresent();
        return work.eligible(work.load(j.tenant, j.resource, false), j.user);
    }

    private void process(Job j) {
        try {
            if (!active(j)) {
                finish(j, null, null, "SUPERSEDED");
                return;
            }
            if (j.abandoned) {
                finish(j, null, null, "INTERRUPTED");
                return;
            }
            if (!authorized(j)) {
                finish(j, null, null, "FAILED");
                return;
            }
            UserContextHolder.runAs(directory.executionUser(j.tenant, j.user), () -> {
                if (j.kind.equals("CHAT")) {
                    var answer = agents.chat(j.tenant, j.user, (String) j.data.get("question"), () -> authorized(j));
                    finish(j, answer, null, "SUCCEEDED");
                } else {
                    var item = work.load(j.tenant, j.resource, false);
                    if (j.kind.equals("ASSIGN")) {
                        finish(j, null, work.resolve(item), "SUCCEEDED");
                    } else {
                        var output = agents.execute(
                                j.tenant,
                                j.user,
                                item.id,
                                item.taskType,
                                id(j.data, "mode"),
                                item.title,
                                work.executionInput(item),
                                runId -> db.update(
                                        "UPDATE org_work_attempt SET agent_run_id=? WHERE tenant_id=? AND id=? AND status='RUNNING'",
                                        runId,
                                        j.tenant,
                                        j.id),
                                () -> authorized(j));
                        finish(j, output, null, "SUCCEEDED");
                    }
                }
            });
        } catch (RuntimeException e) {
            log.warn(
                    "Organization job {} requires attention ({})",
                    j.id,
                    e.getClass().getSimpleName());
            finish(j, null, null, "FAILED");
        }
    }

    private void finish(Job j, OrganizationAgentService.Result result, String assignee, String outcome) {
        store.tx.executeWithoutResult(tx -> {
            if (db.update(
                            "UPDATE org_worker SET lease_id=NULL,lease_until=NULL WHERE tenant_id=? AND user_id=? AND lease_id=?",
                            j.tenant,
                            j.user,
                            j.lease)
                    != 1) return;
            var status = outcome;
            // A late response never commits. If this worker still owns the row, resolve the
            // interrupted item here instead of deleting the only job that could wake it.
            if (!active(j)) status = "INTERRUPTED";
            boolean failed = !"SUCCEEDED".equals(status);
            if (j.kind.equals("CHAT")) {
                if (!failed) agents.checkCurrent(j.tenant, j.user, result.policyVersion());
                messages.reply(
                        j.tenant,
                        j.resource,
                        j.user,
                        j.data,
                        failed ? "本次智能体回复未完成，请检查授权或稍后重试。" : result.text(),
                        failed);
            } else {
                var w = work.load(j.tenant, j.resource, true);
                if (w.version != j.version || w.closed() || w.expired()) status = "SUPERSEDED";
                else if (w.assigneeUserId != null && !work.eligible(w, w.assigneeUserId)) {
                    work.withdraw(w);
                    status = "SUPERSEDED";
                } else if (failed) work.failed(w);
                else if (j.kind.equals("ASSIGN")) work.dispatch(w, assignee);
                else work.receive(w, result);
            }
            if (j.kind.equals("EXECUTE"))
                db.update(
                        """
                UPDATE org_work_attempt SET status=?,finished_at=?,app_id=?,agent_version_id=?,policy_version=?
                WHERE tenant_id=? AND id=?
                """,
                        status,
                        now(),
                        result == null ? null : result.appId(),
                        result == null ? null : result.versionId(),
                        result == null ? null : result.policyVersion(),
                        j.tenant,
                        j.id);
            if (db.update("DELETE FROM org_job WHERE tenant_id=? AND id=? AND lease_id=?", j.tenant, j.id, j.lease)
                    != 1) throw conflict();
        });
    }
}
