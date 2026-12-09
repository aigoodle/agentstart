package io.aigoodle.artifact;
/** Durable file contract. Addresses belong to this application, never to a model vendor. */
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
