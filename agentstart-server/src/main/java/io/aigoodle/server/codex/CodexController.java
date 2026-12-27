package io.aigoodle.server.codex;

import io.aigoodle.plugin.codex.CodexAccess;
import io.aigoodle.plugin.codex.CodexJobs;
import io.aigoodle.plugin.codex.CodexJobs.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Callable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.codec.DecodingException;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.*;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Dedicated device and application credentials. Never fall back to the demo user or a user-supplied tenant. */
@RestController
@RequestMapping("${spring-agent.web.base-path:/agent-start}/codex/v1")
@ConditionalOnProperty(prefix = "spring-agent.codex", name = "enabled", havingValue = "true")
public class CodexController {
    private static final String ATTEMPT = "/worker/jobs/{jobId}/attempts/{attemptId}";
    private final CodexJobs jobs;
    private final CodexAccess access;
    private final CodexRequests bodies;

    public CodexController(CodexJobs jobs, CodexAccess access) {
        this.jobs = jobs;
        this.access = access;
        this.bodies = new CodexRequests(access.maxBytes());
    }

    record ClaimRequest(String claimRequestId, Integer waitSeconds) {}

    record Heartbeat(String phase, String message) {}

    record Renewal(Instant leaseUntil) {}

    @PostMapping("/jobs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Mono<Job> create(ServerHttpRequest request) {
        var caller = access.caller(authorization(request));
        return bodies.json(request, Create.class).flatMap(body -> blocking(() -> jobs.create(caller, body, null)));
    }

    @GetMapping("/jobs/{jobId}")
    public Mono<ResponseEntity<Job>> get(ServerHttpRequest request, @PathVariable String jobId) {
        var caller = access.caller(authorization(request));
        return blocking(() -> jobs.get(caller, jobId))
                .map(job ->
                        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(job));
    }

    @PostMapping("/jobs/{jobId}/cancel")
    public Mono<Job> cancel(ServerHttpRequest request, @PathVariable String jobId) {
        var caller = access.caller(authorization(request));
        return blocking(() -> jobs.cancel(caller, jobId));
    }

    @GetMapping("/jobs/{jobId}/artifacts/{artifactId}")
    public Mono<ResponseEntity<byte[]>> download(
            ServerHttpRequest request, @PathVariable String jobId, @PathVariable String artifactId) {
        var caller = access.caller(authorization(request));
        return blocking(() -> jobs.download(caller, jobId, artifactId)).map(CodexController::attachment);
    }

    @PostMapping("/worker/claim")
    public Mono<ResponseEntity<Claim>> claim(ServerHttpRequest request) {
        var worker = access.worker(authorization(request));
        return bodies.json(request, ClaimRequest.class).flatMap(body -> {
            if (body.claimRequestId() == null
                    || body.claimRequestId().isBlank()
                    || body.claimRequestId().length() > 128
                    || body.waitSeconds() == null
                    || body.waitSeconds() < 0
                    || body.waitSeconds() > 25) {
                throw new Problem(400, "INVALID_CLAIM", "领取请求号或等待时间无效");
            }
            long deadline =
                    System.nanoTime() + Duration.ofSeconds(body.waitSeconds()).toNanos();
            return poll(worker, body.claimRequestId(), deadline)
                    .map(claim -> ResponseEntity.ok()
                            .cacheControl(CacheControl.noStore())
                            .body(claim))
                    .defaultIfEmpty(ResponseEntity.noContent().build());
        });
    }

    // Only retry empty reads. No JDBC connection or platform thread is held during the delay.
    private Mono<Claim> poll(Worker worker, String requestId, long deadline) {
        return blocking(() -> jobs.claim(worker, requestId)).switchIfEmpty(Mono.defer(() -> {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return Mono.empty();
            return Mono.delay(Duration.ofNanos(Math.min(remaining, 500_000_000L)))
                    .flatMap(tick -> poll(worker, requestId, deadline));
        }));
    }

    @PostMapping(ATTEMPT + "/heartbeat")
    public Mono<Renewal> heartbeat(
            ServerHttpRequest request, @PathVariable String jobId, @PathVariable String attemptId) {
        var lease = lease(request, jobId, attemptId);
        return bodies.json(request, Heartbeat.class).flatMap(body -> {
            if (!"RUNNING".equals(body.phase()) && !"UPLOADING".equals(body.phase())
                    || body.message() != null && body.message().length() > 512) {
                throw new Problem(400, "INVALID_HEARTBEAT", "执行阶段或进度信息无效");
            }
            return blocking(() -> new Renewal(jobs.heartbeat(lease, body.phase(), body.message())));
        });
    }

    @GetMapping(ATTEMPT + "/inputs/{artifactId}")
    public Mono<ResponseEntity<byte[]>> input(
            ServerHttpRequest request,
            @PathVariable String jobId,
            @PathVariable String attemptId,
            @PathVariable String artifactId) {
        var lease = lease(request, jobId, attemptId);
        return blocking(() -> jobs.input(lease, artifactId)).map(CodexController::attachment);
    }

    @PostMapping(ATTEMPT + "/artifacts")
    public Mono<Upload> upload(ServerHttpRequest request, @PathVariable String jobId, @PathVariable String attemptId) {
        var lease = lease(request, jobId, attemptId);
        return bodies.multipart(request)
                .flatMap(body -> blocking(() -> jobs.upload(lease, body.slot(), body.sha256(), body.bytes())));
    }

    @PostMapping(ATTEMPT + "/complete")
    public Mono<Job> complete(ServerHttpRequest request, @PathVariable String jobId, @PathVariable String attemptId) {
        var lease = lease(request, jobId, attemptId);
        return bodies.json(request, Complete.class).flatMap(body -> blocking(() -> jobs.complete(lease, body)));
    }

    @PostMapping(ATTEMPT + "/fail")
    public Mono<Job> fail(ServerHttpRequest request, @PathVariable String jobId, @PathVariable String attemptId) {
        var lease = lease(request, jobId, attemptId);
        return bodies.json(request, Fail.class).flatMap(body -> blocking(() -> jobs.fail(lease, body)));
    }

    private static String authorization(ServerHttpRequest request) {
        var values = request.getHeaders().get(HttpHeaders.AUTHORIZATION);
        if (values == null || values.size() != 1) throw new Problem(401, "UNAUTHORIZED", "需要有效的访问凭据");
        return values.getFirst();
    }

    private Lease lease(ServerHttpRequest request, String jobId, String attemptId) {
        var worker = access.worker(authorization(request));
        var tokens = request.getHeaders().get("X-Lease-Token");
        if (tokens == null || tokens.size() != 1 || tokens.getFirst().isBlank()) {
            throw new Problem(401, "LEASE_REQUIRED", "需要有效的任务租约");
        }
        return new Lease(worker, jobId, attemptId, tokens.getFirst());
    }

    private static <T> Mono<T> blocking(Callable<T> work) {
        return Mono.fromCallable(work).subscribeOn(Schedulers.boundedElastic());
    }

    private static ResponseEntity<byte[]> attachment(Binary binary) {
        var disposition = ContentDisposition.attachment()
                .filename(binary.filename().replaceAll("[\\p{Cntrl}/\\\\]", "_"), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(binary.bytes());
    }

    @ExceptionHandler(Problem.class)
    public ResponseEntity<ErrorInfo> problem(Problem problem) {
        return ResponseEntity.status(problem.status)
                .cacheControl(CacheControl.noStore())
                .body(new ErrorInfo(problem.code, problem.getMessage()));
    }

    @ExceptionHandler(DataBufferLimitException.class)
    public ResponseEntity<ErrorInfo> tooLarge() {
        return problem(new Problem(413, "TOO_LARGE", "请求超过大小限制"));
    }

    @ExceptionHandler({DecodingException.class, InvalidMediaTypeException.class})
    public ResponseEntity<ErrorInfo> malformed() {
        return problem(new Problem(400, "INVALID_REQUEST", "请求格式无效"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorInfo> unexpected() {
        return problem(new Problem(500, "INTERNAL_ERROR", "暂时无法处理请求"));
    }
}
