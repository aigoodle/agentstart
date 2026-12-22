package io.aigoodle.artifact;
/** Archived file contract. URLs point to the configured object store after transfer, never to the generation service. */
public record ArtifactFile(
        String artifactId,
        String filename,
        String kind,
        String mimeType,
        long byteSize,
        String status,
        String url,
        String previewUrl,
        String downloadUrl) {}
