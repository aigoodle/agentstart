package io.aigoodle.plugin.codex;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Trusted callers are derived from deployment configuration, never from a JSON principal. */
public interface CodexJobs {
    record Caller(String tenant, String owner, String clientId, Set<String> targets) {}

    record Worker(String tenant, String targetId) {}

    record Create(
            String clientRequestId,
            String targetId,
            String instruction,
            List<String> inputArtifactIds,
            String outputMode,
            List<String> requiredFiles,
            Integer timeoutSeconds) {}

    record Origin(String appId, String conversationId, String executionId, String runId, String nodeId) {}

    record Result(String text, List<String> artifactIds) {}

    record ErrorInfo(String code, String message) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Job(
            String jobId,
            String status,
            String targetId,
            String instruction,
            List<String> inputArtifactIds,
            String outputMode,
            List<String> requiredFiles,
            Instant deadlineAt,
            Result result,
            ErrorInfo error) {}

    record Claim(Job job, String attemptId, String leaseToken, Instant leaseUntil) {
        @Override
        public String toString() {
            return "Claim[attemptId=" + attemptId + "]";
        }
    }

    record Lease(Worker worker, String jobId, String attemptId, String token) {
        @Override
        public String toString() {
            return "Lease[attemptId=" + attemptId + "]";
        }
    }

    record Upload(String artifactId, String slot, String sha256) {}

    record Binary(String filename, String mimeType, byte[] bytes) {}

    record Complete(String requestId, String text, List<String> artifactIds) {}

    record Fail(String requestId, String code, String message) {}

    Job create(Caller caller, Create request, Origin origin);

    Job get(Caller caller, String jobId);

    Job cancel(Caller caller, String jobId);

    Binary download(Caller caller, String jobId, String artifactId);
    /** One nonblocking attempt. Return null for an empty queue. */
    Claim claim(Worker worker, String claimRequestId);

    Instant heartbeat(Lease lease, String phase, String message);

    Binary input(Lease lease, String artifactId);

    Upload upload(Lease lease, String slot, String sha256, byte[] bytes);

    Job complete(Lease lease, Complete request);

    Job fail(Lease lease, Fail request);

    class Problem extends RuntimeException {
        public final int status;
        public final String code;

        public Problem(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }
}
