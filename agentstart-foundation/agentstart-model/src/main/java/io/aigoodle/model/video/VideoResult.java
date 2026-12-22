package io.aigoodle.model.video;

import java.util.Map;

public record VideoResult(Status status, String videoUrl, String errorCode, Map<String, Object> usage,
                          Diagnostic diagnostic) {
    public VideoResult(Status status, String videoUrl, String errorCode, Map<String, Object> usage) {
        this(status, videoUrl, errorCode, usage, null);
    }

    /** Separate from billable usage and never populated from free-form provider messages. */
    public record Diagnostic(String stage, Map<String, Integer> metrics) {
        public Diagnostic {
            metrics = metrics == null ? Map.of() : Map.copyOf(metrics);
        }
    }

    public enum Status {
        QUEUED,
        RUNNING,
        SUCCEEDED,
        FAILED,
        CANCELLED,
        EXPIRED
    }

    public VideoResult {
        usage = usage == null ? Map.of() : Map.copyOf(usage);
    }

    public boolean terminal() {
        return status != Status.QUEUED && status != Status.RUNNING;
    }
}
