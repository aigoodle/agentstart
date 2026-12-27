package io.aigoodle.plugin.codex;

import static io.aigoodle.plugin.codex.CodexAccess.hash;

import io.aigoodle.common.util.JsonUtils;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Each mutation locks the job first, then changes its attempt in the same transaction.
 * Files are reserved separately to avoid holding the job lock during object storage I/O.
 * Dead workers are never assumed to have run side-effect-free tasks.
 */
public final class JdbcCodexJobs implements CodexJobs {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate queries;
    private final TransactionTemplate tx;
    private final CodexFiles files;
    private final CodexAccess access;
    private final Clock clock;
    private final long leaseMillis;

    public JdbcCodexJobs(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions,
            CodexFiles files,
            Clock clock,
            Duration leaseDuration,
            CodexAccess access) {
        this.access = Objects.requireNonNull(access);
        this.jdbc = jdbc;
        this.queries = new NamedParameterJdbcTemplate(jdbc);
        this.tx = new TransactionTemplate(transactions);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.files = files;
        this.clock = clock;
        this.leaseMillis = leaseDuration.toMillis();
        if (leaseMillis < 1) throw new IllegalArgumentException("Lease duration must be positive");
    }

    private record Row(
            String id,
            Caller caller,
            Create request,
            Origin origin,
            String status,
            long deadline,
            Result result,
            ErrorInfo error) {
        Job view() {
            return new Job(
                    id,
                    status,
                    request.targetId(),
                    request.instruction(),
                    request.inputArtifactIds(),
                    request.outputMode(),
                    request.requiredFiles(),
                    Instant.ofEpochMilli(deadline),
                    result,
                    error);
        }

        boolean active() {
            return "RUNNING".equals(status) || "UPLOADING".equals(status);
        }
    }

    private static final RowMapper<Row> ROW = (rs, n) -> new Row(
            rs.getString("job_id"),
            new Caller(
                    rs.getString("tenant_id"),
                    rs.getString("owner_id"),
                    rs.getString("client_id"),
                    Set.of(rs.getString("target_id"))),
            JsonUtils.parse(rs.getString("request_json"), Create.class),
            JsonUtils.parse(rs.getString("origin_json"), Origin.class),
            rs.getString("status"),
            rs.getLong("deadline_at"),
            JsonUtils.parse(rs.getString("result_json"), Result.class),
            JsonUtils.parse(rs.getString("error_json"), ErrorInfo.class));

    @Override
    public Job create(Caller caller, Create request, Origin origin) {
        Create cmd = validate(request);
        if (!caller.targets().contains(cmd.targetId()) || !access.stillGranted(caller, origin, cmd.targetId())) {
            throw new Problem(403, "TARGET_DENIED", "未授权的执行目标");
        }
        Job existing = findRequest(caller, cmd, origin);
        if (existing != null) return existing;
        cmd.inputArtifactIds().forEach(id -> files.checkInput(caller, id));
        try {
            return tx.execute(t -> {
                long now = clock.millis();
                String id = freshId();
                jdbc.update(
                        """
                        INSERT INTO codex_job(job_id, tenant_id, owner_id, client_id, client_request_id,
                          target_id, request_json, origin_json, status, created_at, deadline_at)
                        VALUES (?,?,?,?,?,?,?,?,'QUEUED',?,?)
                        """,
                        id,
                        caller.tenant(),
                        caller.owner(),
                        caller.clientId(),
                        cmd.clientRequestId(),
                        cmd.targetId(),
                        JsonUtils.toJson(cmd),
                        JsonUtils.toJson(origin),
                        now,
                        now + cmd.timeoutSeconds() * 1000L);
                return locked(id).view();
            });
        } catch (DuplicateKeyException race) {
            // PostgreSQL rejects all further reads in a transaction that just lost a unique-key race.
            Job winner = findRequest(caller, cmd, origin);
            if (winner != null) return winner;
            throw race;
        }
    }

    private Job findRequest(Caller caller, Create cmd, Origin origin) {
        return tx.execute(t -> {
            var rows = jdbc.query(
                    """
                    SELECT * FROM codex_job WHERE tenant_id=? AND client_id=? AND client_request_id=? FOR UPDATE
                    """,
                    ROW,
                    caller.tenant(),
                    caller.clientId(),
                    cmd.clientRequestId());
            if (rows.isEmpty()) return null;
            Row row = rows.getFirst();
            if (!caller.owner().equals(row.caller().owner())
                    || !cmd.equals(row.request())
                    || !Objects.equals(origin, row.origin())) {
                throw conflict("REQUEST_CONFLICT", "请求号已用于其他任务内容");
            }
            return expireIfDue(row).view();
        });
    }

    @Override
    public Job get(Caller caller, String jobId) {
        return tx.execute(t -> owned(caller, jobId).view());
    }

    @Override
    public Job cancel(Caller caller, String jobId) {
        return tx.execute(t -> {
            Row row = owned(caller, jobId);
            if ("CANCELLED".equals(row.status())) return row.view();
            if (!row.active() && !"QUEUED".equals(row.status())) {
                throw conflict("TERMINAL", "任务已结束");
            }
            return finish(row, "CANCELLED", null, null, null).view();
        });
    }

    @Override
    public Binary download(Caller caller, String jobId, String artifactId) {
        Job job = get(caller, jobId);
        if (!"SUCCEEDED".equals(job.status()) || !job.result().artifactIds().contains(artifactId)) {
            throw missing();
        }
        return files.read(caller, artifactId);
    }

    private Row owned(Caller caller, String jobId) {
        if (caller.targets().isEmpty()) throw missing();
        var rows = queries.query(
                """
                SELECT * FROM codex_job WHERE job_id=:id AND tenant_id=:tenant AND owner_id=:owner
                  AND client_id=:client AND target_id IN (:targets) FOR UPDATE
                """,
                Map.of(
                        "id",
                        jobId,
                        "tenant",
                        caller.tenant(),
                        "owner",
                        caller.owner(),
                        "client",
                        caller.clientId(),
                        "targets",
                        caller.targets()),
                ROW);
        if (rows.isEmpty()) throw missing();
        return expireIfDue(rows.getFirst());
    }

    @Override
    public Claim claim(Worker worker, String claimRequestId) {
        requireText(claimRequestId, 128);
        try {
            return tx.execute(t -> {
                Claim replay = replayClaim(worker, claimRequestId);
                if (replay != null) return replay;
                var busy = jdbc.queryForList(
                        """
                        SELECT job_id FROM codex_attempt WHERE tenant_id=? AND target_id=? AND active_slot=1
                        """,
                        String.class,
                        worker.tenant(),
                        worker.targetId());
                if (!busy.isEmpty() && expireIfDue(locked(busy.getFirst())).active()) {
                    return replayClaim(worker, claimRequestId);
                }
                var queued = jdbc.query(
                        """
                        SELECT * FROM codex_job WHERE tenant_id=? AND target_id=? AND status='QUEUED'
                        AND deadline_at>? ORDER BY created_at, job_id LIMIT 1 FOR UPDATE
                        """,
                        ROW,
                        worker.tenant(),
                        worker.targetId(),
                        clock.millis());
                if (queued.isEmpty()) return replayClaim(worker, claimRequestId);
                Row row = queued.getFirst();
                if (!"QUEUED".equals(expireIfDue(row).status())) return replayClaim(worker, claimRequestId);
                String token = freshId();
                String attemptId = freshId();
                long until = leaseUntil(row);
                jdbc.update(
                        """
                        INSERT INTO codex_attempt(attempt_id,job_id,tenant_id,target_id,claim_request_id,
                            active_slot,lease_until,lease_token,token_hash) VALUES (?,?,?,?,?,1,?,?,?)
                        """,
                        attemptId,
                        row.id(),
                        worker.tenant(),
                        worker.targetId(),
                        claimRequestId,
                        until,
                        token,
                        hash(token));
                jdbc.update("UPDATE codex_job SET status='RUNNING' WHERE job_id=?", row.id());
                return new Claim(locked(row.id()).view(), attemptId, token, Instant.ofEpochMilli(until));
            });
        } catch (DuplicateKeyException concurrentClaim) {
            // One worker slot per tenant and target, even across different service instances.
            return tx.execute(t -> replayClaim(worker, claimRequestId));
        }
    }

    private Claim replayClaim(Worker worker, String claimRequestId) {
        var claimed = jdbc.queryForList(
                """
                SELECT job_id FROM codex_attempt WHERE tenant_id=? AND target_id=? AND claim_request_id=?
                """,
                String.class,
                worker.tenant(),
                worker.targetId(),
                claimRequestId);
        if (claimed.isEmpty()) return null;
        Row row = expireIfDue(locked(claimed.getFirst()));
        if (!row.active()) throw inactive();
        return jdbc.queryForObject(
                """
                SELECT attempt_id,lease_token,lease_until FROM codex_attempt WHERE job_id=?
                """,
                (rs, n) -> new Claim(
                        row.view(),
                        rs.getString("attempt_id"),
                        rs.getString("lease_token"),
                        Instant.ofEpochMilli(rs.getLong("lease_until"))),
                row.id());
    }

    @Override
    public Instant heartbeat(Lease lease, String phase, String message) {
        if (!"RUNNING".equals(phase) && !"UPLOADING".equals(phase)) throw invalid();
        if (message != null && (message.length() > 512 || message.indexOf(0) >= 0)) throw invalid();
        return tx.execute(t -> {
            Row row = leased(lease, true);
            if ("UPLOADING".equals(phase)) {
                if (row.request().requiredFiles().isEmpty()) throw invalid();
                uploading(row);
            }
            long until = leaseUntil(row);
            jdbc.update(
                    "UPDATE codex_attempt SET lease_until=?, progress_message=? WHERE attempt_id=?",
                    until,
                    message,
                    lease.attemptId());
            return Instant.ofEpochMilli(until);
        });
    }

    @Override
    public Binary input(Lease lease, String artifactId) {
        Row row = leased(lease, false);
        if (!row.request().inputArtifactIds().contains(artifactId)) throw missing();
        Binary data = files.read(row.caller(), artifactId);
        // The object read may have outlived the lease, or a cancellation may have arrived.
        leased(lease, false);
        return data;
    }

    @Override
    public Upload upload(Lease lease, String slot, String sha256, byte[] bytes) {
        Row row = leased(lease, false);
        if (slot == null || !row.request().requiredFiles().contains(slot)) {
            throw new Problem(403, "UNEXPECTED_FILE", "该文件不在交付清单内");
        }
        if (bytes == null || bytes.length == 0 || !hash(bytes).equals(sha256)) {
            throw new Problem(400, "DIGEST_MISMATCH", "文件为空或内容摘要不匹配");
        }
        Upload existing = findUpload(lease, slot, sha256);
        if (existing != null) return existing;
        try {
            return tx.execute(t -> {
                jdbc.update(
                        "INSERT INTO codex_job_artifact(attempt_id,slot,sha256) VALUES (?,?,?)",
                        lease.attemptId(),
                        slot,
                        sha256);
                String artifact =
                        files.stage(row.caller(), row.id(), lease.attemptId(), row.origin(), slot, sha256, bytes);
                uploading(leased(lease, true));
                jdbc.update(
                        "UPDATE codex_job_artifact SET artifact_id=? WHERE attempt_id=? AND slot=?",
                        artifact,
                        lease.attemptId(),
                        slot);
                return new Upload(artifact, slot, sha256);
            });
        } catch (DuplicateKeyException race) {
            Upload winner = findUpload(lease, slot, sha256);
            if (winner != null) return winner;
            throw race;
        }
    }

    private void uploading(Row row) {
        if ("RUNNING".equals(row.status())) {
            jdbc.update("UPDATE codex_job SET status='UPLOADING' WHERE job_id=?", row.id());
        }
    }

    private static final RowMapper<Upload> UPLOAD =
            (rs, n) -> new Upload(rs.getString("artifact_id"), rs.getString("slot"), rs.getString("sha256"));

    private Upload findUpload(Lease lease, String slot, String sha256) {
        var matches = jdbc.query(
                "SELECT * FROM codex_job_artifact WHERE attempt_id=? AND slot=?", UPLOAD, lease.attemptId(), slot);
        if (matches.isEmpty()) return null;
        if (!sha256.equals(matches.getFirst().sha256())) {
            throw conflict("SLOT_CONFLICT", "同一文件名已上传不同内容");
        }
        leased(lease, false);
        return matches.getFirst();
    }

    @Override
    public Job complete(Lease lease, Complete request) {
        requireText(request.requestId(), 128);
        requireText(request.text(), 64000);
        List<String> ids = ids(request.artifactIds());
        var result = new Result(request.text(), ids);
        String receipt = receipt("complete", request.requestId(), result);
        return tx.execute(t -> {
            Row row = forReceipt(lease, receipt);
            if (!row.active()) return row.view();
            List<Upload> uploads =
                    jdbc.query("SELECT * FROM codex_job_artifact WHERE attempt_id=?", UPLOAD, lease.attemptId());
            if (uploads.size() != row.request().requiredFiles().size()
                    || uploads.size() != ids.size()
                    || uploads.stream().anyMatch(u -> !ids.contains(u.artifactId()))) {
                throw conflict("DELIVERY_MISMATCH", "必须提交本轮完整的成果清单");
            }
            for (Upload upload : uploads) files.publish(row.caller(), row.id(), lease.attemptId(), upload);
            return finish(leased(lease, true), "SUCCEEDED", result, null, receipt)
                    .view();
        });
    }

    @Override
    public Job fail(Lease lease, Fail request) {
        requireText(request.requestId(), 128);
        requireText(request.code(), 128);
        requireText(request.message(), 2048);
        ErrorInfo error = new ErrorInfo(request.code(), request.message());
        String receipt = receipt("fail", request.requestId(), error);
        String status =
                switch (error.code()) {
                    case "BLOCKED", "OUTCOME_UNKNOWN" -> "NEEDS_ATTENTION";
                    default -> "FAILED";
                };
        return tx.execute(t -> {
            Row row = forReceipt(lease, receipt);
            return row.active() ? finish(row, status, null, error, receipt).view() : row.view();
        });
    }

    private static String receipt(String action, String requestId, Object body) {
        return hash(JsonUtils.toJson(List.of(action, requestId, body)));
    }

    private Row forReceipt(Lease lease, String receipt) {
        Row row = authorized(lease, true);
        if (row.active()) return row;
        String previous = jdbc.queryForObject(
                "SELECT receipt_hash FROM codex_attempt WHERE attempt_id=?", String.class, lease.attemptId());
        if (!receipt.equals(previous)) throw inactive();
        return row;
    }

    private Row leased(Lease lease, boolean lock) {
        Row row = authorized(lease, lock);
        if (!row.active()) throw inactive();
        return row;
    }

    private Row authorized(Lease lease, boolean lock) {
        if (lease.token() == null || lease.token().length() > 128) throw inactive();
        var rows = jdbc.query(
                """
                SELECT * FROM codex_job WHERE job_id=? AND tenant_id=? AND target_id=? AND EXISTS
                (SELECT 1 FROM codex_attempt a WHERE a.job_id=codex_job.job_id AND a.attempt_id=? AND a.token_hash=?)
                """
                        + (lock ? " FOR UPDATE" : ""),
                ROW,
                lease.jobId(),
                lease.worker().tenant(),
                lease.worker().targetId(),
                lease.attemptId(),
                hash(lease.token()));
        if (rows.isEmpty()) throw inactive();
        Row row = rows.getFirst();
        if (!granted(row) || row.active() && due(row)) throw inactive();
        return row;
    }

    private long leaseUntil(Row row) {
        return Math.min(clock.millis() + leaseMillis, row.deadline());
    }

    private Row finish(Row row, String status, Result result, ErrorInfo error, String receipt) {
        jdbc.update(
                "UPDATE codex_job SET status=?, result_json=?, error_json=? WHERE job_id=?",
                status,
                JsonUtils.toJson(result),
                JsonUtils.toJson(error),
                row.id());
        jdbc.update(
                """
                UPDATE codex_attempt SET active_slot=NULL,lease_token=NULL,receipt_hash=? WHERE job_id=?
                """,
                receipt,
                row.id());
        return new Row(row.id(), row.caller(), row.request(), row.origin(), status, row.deadline(), result, error);
    }

    /** Bounded sweep. Foreground reads and claims also enforce deadlines without depending on a scheduler. */
    public void expire() {
        long now = clock.millis();
        var due = jdbc.queryForList(
                """
                SELECT j.job_id FROM codex_job j LEFT JOIN codex_attempt a ON j.job_id=a.job_id
                WHERE j.status IN ('QUEUED','RUNNING','UPLOADING')
                  AND (j.deadline_at<=? OR a.lease_until<=?) ORDER BY j.deadline_at LIMIT 128
                """,
                String.class,
                now,
                now);
        for (String id : due) tx.executeWithoutResult(t -> expireIfDue(locked(id)));
    }

    private Row locked(String id) {
        return jdbc.queryForObject("SELECT * FROM codex_job WHERE job_id=? FOR UPDATE", ROW, id);
    }

    private boolean due(Row row) {
        long now = clock.millis();
        return row.deadline() <= now
                || (row.active()
                        && jdbc.queryForObject(
                                        "SELECT lease_until FROM codex_attempt WHERE job_id=?", Long.class, row.id())
                                <= now);
    }

    private boolean granted(Row row) {
        return access.stillGranted(row.caller(), row.origin(), row.request().targetId());
    }

    private Row expireIfDue(Row row) {
        if (!row.active() && !"QUEUED".equals(row.status())) return row;
        if (!granted(row)) {
            return finish(
                    row,
                    row.active() ? "NEEDS_ATTENTION" : "CANCELLED",
                    null,
                    new ErrorInfo("GRANT_REVOKED", "派单授权已撤销"),
                    null);
        }
        if (!due(row)) return row;
        if (clock.millis() >= row.deadline()) {
            return finish(row, "TIMED_OUT", null, new ErrorInfo("TIMED_OUT", "已超过任务截止时间"), null);
        }
        return finish(row, "NEEDS_ATTENTION", null, new ErrorInfo("LEASE_EXPIRED", "执行机失联，需核对执行结果"), null);
    }

    private Create validate(Create request) {
        requireText(request.clientRequestId(), 128);
        requireText(request.targetId(), 128);
        requireText(request.instruction(), 64000);
        int timeout = request.timeoutSeconds() == null ? 1800 : request.timeoutSeconds();
        if (timeout < 60 || timeout > 86400) throw invalid();
        List<String> required = request.requiredFiles() == null ? List.of() : request.requiredFiles();
        String expected = required.isEmpty() ? "RESULT_ONLY" : "FILES_REQUIRED";
        if (!expected.equals(request.outputMode()) || required.size() > 32) throw invalid();
        Set<String> names = new HashSet<>();
        for (String slot : required) {
            requireText(slot, 180);
            files.checkSlot(slot);
            if (!names.add(Normalizer.normalize(slot, Normalizer.Form.NFC).toLowerCase(Locale.ROOT))) throw invalid();
        }
        return new Create(
                request.clientRequestId(),
                request.targetId(),
                request.instruction(),
                ids(request.inputArtifactIds()),
                expected,
                List.copyOf(required),
                timeout);
    }

    private static List<String> ids(List<String> ids) {
        if (ids == null) return List.of();
        if (ids.size() > 32 || new HashSet<>(ids).size() != ids.size()) throw invalid();
        ids.forEach(id -> requireText(id, 128));
        return List.copyOf(ids);
    }

    private static void requireText(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || value.indexOf(0) >= 0) throw invalid();
    }

    private static String freshId() {
        return UUID.randomUUID().toString();
    }

    private static Problem invalid() {
        return new Problem(400, "INVALID_REQUEST", "请检查请求内容、交付方式与参数范围");
    }

    private static Problem missing() {
        return new Problem(404, "NOT_FOUND", "任务或文件不可见");
    }

    private static Problem conflict(String code, String message) {
        return new Problem(409, code, message);
    }

    private static Problem inactive() {
        return conflict("LEASE_INACTIVE", "该轮次的执行授权已失效");
    }
}
