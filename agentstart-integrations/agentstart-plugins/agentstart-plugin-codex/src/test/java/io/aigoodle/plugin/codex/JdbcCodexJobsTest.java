package io.aigoodle.plugin.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.aigoodle.plugin.codex.CodexJobs.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class JdbcCodexJobsTest {
    private static final Caller CALLER = new Caller("tenant", "owner", "app", Set.of("device"));
    private static final Worker WORKER = new Worker("tenant", "device");
    private static final Complete DONE = new Complete("finish", "ok", List.of());

    private final JdbcDataSource dataSource = new JdbcDataSource();
    private final TestClock clock = new TestClock();
    private final CountingFiles files = new CountingFiles();
    private JdbcCodexJobs jobs;

    @BeforeEach
    void prepare() {
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000");
        new ResourceDatabasePopulator(new ClassPathResource("db/codex-schema.sql")).execute(dataSource);
        jobs = service();
    }

    private JdbcCodexJobs service() {
        return service("app");
    }

    private JdbcCodexJobs service(String clientId) {
        var access = new CodexAccess(new CodexProperties(
                false,
                2048,
                20,
                List.of(new CodexProperties.Client(
                        clientId, "tenant", "owner", Set.of("device"), CodexAccess.hash("client"))),
                List.of(new CodexProperties.Device("tenant", "device", CodexAccess.hash("device"))),
                List.of()));
        return new JdbcCodexJobs(
                new JdbcTemplate(dataSource),
                new DataSourceTransactionManager(dataSource),
                files,
                clock,
                Duration.ofSeconds(20),
                access);
    }

    @Test
    void revokedApplicationCannotLeaveARunnableQueueOrContinueWriting() {
        jobs.create(CALLER, request("active"), null);
        var claim = jobs.claim(WORKER, "first");
        jobs.create(CALLER, request("queued"), null);
        var changed = service("other");
        problem(409, () -> changed.heartbeat(lease(claim), "RUNNING", null));
        problem(409, () -> changed.claim(WORKER, "first"));
        problem(409, () -> changed.complete(lease(claim), DONE));
        assertThat(changed.claim(WORKER, "other-poll")).isNull();
        assertThat(jobs.get(CALLER, claim.job().jobId()).status()).isEqualTo("NEEDS_ATTENTION");
        assertThat(jobs.claim(WORKER, "empty")).isNull();
        var other = new Caller("tenant", "owner", "other", Set.of("device"));
        var next = changed.create(other, request("latest"), null);
        assertThat(changed.claim(WORKER, "last").job().jobId()).isEqualTo(next.jobId());
    }

    @Test
    void sameRequestSurvivesRacingSubmissionsAndRecreatedService() throws Exception {
        var submitted = parallel(() -> service().create(CALLER, request("new"), null));
        Job job = submitted.getFirst();
        assertThat(submitted).containsOnly(job);
        assertThat(job.deadlineAt()).isEqualTo(clock.instant().plusSeconds(60));
        assertThat(service().create(CALLER, request("new"), null)).isEqualTo(job);
        problem(409, () -> jobs.create(CALLER, request("new", "x.md"), null));
        assertThat(count("codex_job")).isOne();
    }

    @Test
    void claimIsIdempotentAndBoundToOneDeviceSlot() throws Exception {
        var first = jobs.create(CALLER, request("first"), null);
        clock.advance(1);
        var second = jobs.create(CALLER, request("second"), null);
        var claims = parallel(() -> service().claim(WORKER, "same-poll"));
        Claim claim = claims.getFirst();
        assertThat(claims).containsOnly(claim);
        assertThat(claim.job().jobId()).isEqualTo(first.jobId());
        assertThat(service().claim(WORKER, "next-poll")).isNull();
        assertThat(count("codex_attempt")).isOne();
        Lease lease = lease(claim);
        clock.advance(10);
        Instant renewed = jobs.heartbeat(lease, "RUNNING", "checking");
        assertThat(renewed).isEqualTo(clock.instant().plusSeconds(20));
        assertThat(service().claim(WORKER, "same-poll").leaseUntil()).isEqualTo(renewed);
        Job result = jobs.complete(lease, DONE);
        assertThat(result.status()).isEqualTo("SUCCEEDED");
        problem(409, () -> jobs.claim(WORKER, "same-poll"));
        assertThat(jobs.claim(WORKER, "next-poll").job().jobId()).isEqualTo(second.jobId());
        clock.advance(400);
        assertThat(service().complete(lease, DONE)).isEqualTo(result);
        problem(409, () -> jobs.complete(lease, new Complete("finish", "other", null)));
        problem(409, () -> jobs.heartbeat(lease, "RUNNING", null));
        problem(409, () -> jobs.cancel(CALLER, first.jobId()));
    }

    @Test
    void competingPollersDoNotRunADifferentJobConcurrently() throws Exception {
        for (int i = 0; i < 4; i++) jobs.create(CALLER, request("job-" + i), null);
        var claims = parallel(() -> service().claim(WORKER, UUID.randomUUID().toString()));
        assertThat(claims).filteredOn(c -> c != null).hasSize(1);
        assertThat(count("codex_attempt")).isOne();
    }

    @Test
    void releaseLeaseWithoutRepeatingWorkAndTimeoutQueuedJobs() {
        var active = jobs.create(CALLER, request("first"), null);
        var lease = lease(jobs.claim(WORKER, "poll"));
        clock.advance(20);
        problem(409, () -> jobs.complete(lease, DONE));
        problem(409, () -> jobs.heartbeat(lease, "RUNNING", null));
        var queued = jobs.create(CALLER, request("second"), null);
        jobs.expire();
        assertThat(jobs.get(CALLER, active.jobId()).status()).isEqualTo("NEEDS_ATTENTION");
        problem(409, () -> jobs.claim(WORKER, "poll"));
        clock.advance(60);
        assertThat(jobs.claim(WORKER, "new-poll")).isNull();
        assertThat(service().get(CALLER, queued.jobId()).status()).isEqualTo("TIMED_OUT");
        assertThat(count("codex_attempt")).isOne();
    }

    @Test
    void heartbeatCannotExtendDeadlineAndCancelRevokesTheLease() {
        Job original = jobs.create(CALLER, request("first"), null);
        clock.advance(55);
        Lease lease = lease(jobs.claim(WORKER, "poll"));
        assertThat(jobs.heartbeat(lease, "RUNNING", null)).isEqualTo(original.deadlineAt());
        clock.advance(5);
        problem(409, () -> jobs.complete(lease, DONE));
        assertThat(jobs.get(CALLER, original.jobId()).status()).isEqualTo("TIMED_OUT");

        Job next = jobs.create(CALLER, request("next"), null);
        Lease cancelled = lease(jobs.claim(WORKER, "poll-2"));
        assertThat(jobs.cancel(CALLER, next.jobId()).status()).isEqualTo("CANCELLED");
        assertThat(jobs.cancel(CALLER, next.jobId()).status()).isEqualTo("CANCELLED");
        problem(409, () -> jobs.complete(cancelled, DONE));
        problem(409, () -> jobs.fail(cancelled, new Fail("x", "FAILED", "late")));
        problem(409, () -> jobs.heartbeat(cancelled, "RUNNING", null));
    }

    @Test
    void failuresHaveReplayableReceiptsAndDoNotResubmitWork() {
        for (String code : List.of("BLOCKED", "OUTCOME_UNKNOWN", "MISSING_OUTPUT")) {
            jobs.create(CALLER, request(code), null);
            Lease lease = lease(jobs.claim(WORKER, code));
            Fail failure = new Fail("no", code, "error");
            Job job = jobs.fail(lease, failure);
            assertThat(job.status()).isEqualTo(code.equals("MISSING_OUTPUT") ? "FAILED" : "NEEDS_ATTENTION");
            assertThat(service().fail(lease, failure)).isEqualTo(job);
            problem(409, () -> jobs.fail(lease, new Fail("no", code, "changed")));
            problem(409, () -> jobs.complete(lease, DONE));
            assertThat(jobs.claim(WORKER, "anything")).isNull();
        }
    }

    @Test
    void scopeIsCheckedForEachAction() {
        Job job = jobs.create(CALLER, request("first"), null);
        for (Caller unauthorized : List.of(
                new Caller("other", "owner", "app", CALLER.targets()),
                new Caller("tenant", "other", "app", CALLER.targets()),
                new Caller("tenant", "owner", "other", CALLER.targets()),
                new Caller("tenant", "owner", "app", Set.of("elsewhere")))) {
            problem(404, () -> jobs.get(unauthorized, job.jobId()));
            problem(404, () -> jobs.cancel(unauthorized, job.jobId()));
        }
        problem(403, () -> jobs.create(new Caller("tenant", "owner", "app", Set.of()), request("x"), null));
        for (Worker other : List.of(new Worker("other", "device"), new Worker("tenant", "other"))) {
            assertThat(jobs.claim(other, "foreign")).isNull();
        }
        Lease lease = lease(jobs.claim(WORKER, "poll"));
        for (Lease bad : List.of(
                new Lease(new Worker("tenant", "other"), job.jobId(), lease.attemptId(), lease.token()),
                new Lease(WORKER, job.jobId(), "wrong", lease.token()),
                new Lease(WORKER, job.jobId(), lease.attemptId(), "wrong"))) {
            problem(409, () -> jobs.complete(bad, DONE));
        }
        problem(404, () -> jobs.input(lease, "other-file"));
        assertThat(jobs.input(lease, "in").filename()).isEqualTo("in");
        problem(403, () -> upload(lease, "forbidden.txt", "contents"));
        problem(409, () -> jobs.complete(lease, new Complete("finish", "ok", List.of("wrong"))));
    }

    @Test
    void uploadsAreIdempotentAndPublishOnlyTheCompleteSet() throws Exception {
        var job = jobs.create(CALLER, request("report", "one.md", "two.md"), null);
        var lease = lease(jobs.claim(WORKER, "poll"));
        var uploads = parallel(() -> upload(lease, "one.md", "first"));
        var first = uploads.getFirst();
        assertThat(uploads).containsOnly(first);
        assertThat(files.staged.get()).isOne();
        assertThat(jobs.get(CALLER, job.jobId()).status()).isEqualTo("UPLOADING");
        problem(400, () -> jobs.upload(lease, "one.md", first.sha256(), new byte[] {1}));
        problem(409, () -> upload(lease, "one.md", "changed"));
        problem(404, () -> jobs.download(CALLER, job.jobId(), first.artifactId()));
        problem(409, () -> jobs.complete(lease, new Complete("finish", "ok", List.of(first.artifactId()))));
        Upload second = upload(lease, "two.md", "second");
        problem(409, () -> jobs.complete(lease, new Complete("finish", "ok", List.of("other", second.artifactId()))));
        assertThat(files.published.get()).isZero();
        Complete done = new Complete("finish", "ok", List.of(second.artifactId(), first.artifactId()));
        Job result = jobs.complete(lease, done);
        assertThat(result.status()).isEqualTo("SUCCEEDED");
        assertThat(service().complete(lease, done)).isEqualTo(result);
        assertThat(files.published.get()).isEqualTo(2);
        assertThat(jobs.download(CALLER, job.jobId(), first.artifactId()).filename())
                .isEqualTo(first.artifactId());
        problem(404, () -> jobs.download(CALLER, job.jobId(), "another"));
    }

    @Test
    void failedStorageRollsBackReservation() {
        jobs.create(CALLER, request("report", "one.md"), null);
        Lease lease = lease(jobs.claim(WORKER, "poll"));
        files.storageDown = true;
        assertThatThrownBy(() -> upload(lease, "one.md", "first")).isInstanceOf(IllegalStateException.class);
        assertThat(count("codex_job_artifact")).isZero();
        files.storageDown = false;
        assertThat(upload(lease, "one.md", "first").slot()).isEqualTo("one.md");
    }

    @Test
    void cancellationDuringStagingInvalidatesTheResult() {
        Job job = jobs.create(CALLER, request("report", "one.md"), null);
        Lease lease = lease(jobs.claim(WORKER, "poll"));
        // REQUIRES_NEW simulates another server cancelling while the object store is busy.
        files.duringStage = () -> service().cancel(CALLER, job.jobId());
        problem(409, () -> upload(lease, "one.md", "stale"));
        assertThat(count("codex_job_artifact")).isZero();
        assertThat(files.published.get()).isZero();
        assertThat(jobs.get(CALLER, job.jobId()).status()).isEqualTo("CANCELLED");
    }

    @Test
    void cancelAndCompleteCannotBothSucceed() throws Exception {
        Job job = jobs.create(CALLER, request("race"), null);
        Lease lease = lease(jobs.claim(WORKER, "poll"));
        AtomicInteger order = new AtomicInteger();
        var replies = parallel(() -> {
            try {
                return order.getAndIncrement() % 2 == 0
                        ? service().cancel(CALLER, job.jobId()).status()
                        : service().complete(lease, DONE).status();
            } catch (Problem e) {
                assertThat(e.status).isEqualTo(409);
                return "conflict";
            }
        });
        String winner = jobs.get(CALLER, job.jobId()).status();
        assertThat(winner).isIn("CANCELLED", "SUCCEEDED");
        assertThat(replies).containsOnly(winner, "conflict");
        assertThat(replies).filteredOn(winner::equals).hasSize(3);
    }

    @Test
    void rejectAmbiguousOrIncompleteContracts() {
        problem(400, () -> jobs.create(CALLER, request("one", "X.md", "x.md"), null));
        problem(
                400,
                () -> jobs.create(
                        CALLER,
                        new Create("bad", "device", "test", List.of("a", "a"), "RESULT_ONLY", null, null),
                        null));
        problem(
                400,
                () -> jobs.create(
                        CALLER, new Create("bad", "device", "test", null, "FILES_REQUIRED", null, null), null));
        problem(
                400,
                () -> jobs.create(
                        CALLER,
                        new Create("bad", "device", "test", null, "RESULT_ONLY", List.of("one.md"), null),
                        null));
        assertThat(count("codex_job")).isZero();
    }

    private int count(String table) {
        return new JdbcTemplate(dataSource).queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private Upload upload(Lease lease, String slot, String text) {
        return jobs.upload(lease, slot, CodexAccess.hash(text), text.getBytes(StandardCharsets.UTF_8));
    }

    private static void problem(int status, Runnable action) {
        assertThat(assertThrows(Problem.class, action::run).status).isEqualTo(status);
    }

    private static Create request(String name, String... files) {
        return new Create(
                name,
                "device",
                "do the work",
                List.of("in"),
                files.length == 0 ? "RESULT_ONLY" : "FILES_REQUIRED",
                List.of(files),
                60);
    }

    private static Lease lease(Claim claim) {
        return new Lease(WORKER, claim.job().jobId(), claim.attemptId(), claim.leaseToken());
    }

    private static <T> List<T> parallel(Callable<T> request) throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CyclicBarrier(6);
            var futures = IntStream.range(0, 6)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return request.call();
                    }))
                    .toList();
            var results = new java.util.ArrayList<T>();
            for (var future : futures) results.add(future.get(10, TimeUnit.SECONDS));
            return results;
        }
    }

    private static final class CountingFiles implements CodexFiles {
        private final AtomicInteger staged = new AtomicInteger();
        private final AtomicInteger published = new AtomicInteger();
        boolean storageDown;
        Runnable duringStage = () -> {};

        @Override
        public void checkInput(Caller caller, String id) {}

        @Override
        public Binary read(Caller caller, String id) {
            return new Binary(id, "text/plain", new byte[] {1});
        }

        @Override
        public void checkSlot(String slot) {}

        @Override
        public String stage(
                Caller caller,
                String jobId,
                String attemptId,
                Origin origin,
                String slot,
                String sha256,
                byte[] bytes) {
            if (storageDown) throw new IllegalStateException("storage unavailable");
            duringStage.run();
            return "file-" + staged.incrementAndGet();
        }

        @Override
        public void publish(Caller caller, String jobId, String attemptId, Upload upload) {
            published.incrementAndGet();
        }
    }

    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-12-25T00:00:00Z");

        void advance(long seconds) {
            now = now.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
