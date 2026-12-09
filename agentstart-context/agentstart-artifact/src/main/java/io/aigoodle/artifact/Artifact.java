package io.aigoodle.artifact;
/** Public metadata never exposes temporary source URLs or object-store credentials. */
public record Artifact(
        String id,
        String conversationId,
        String executionId,
        String runId,
        String nodeId,
        String source,
        String title,
        String filename,
        String kind,
        String mimeType,
        long byteSize,
        String status,
        int attempts,
        long createdAt,
        String errorCode) {}
