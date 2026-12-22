package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;
import static io.aigoodle.common.context.UserContextHolder.currentUserId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/artifacts")
@ConditionalOnBean(ArtifactService.class)
public class ArtifactController {
    private final ArtifactService service;

    public ArtifactController(ArtifactService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<Artifact>> list(
            @RequestParam(defaultValue = "100") int limit, @RequestParam(defaultValue = "0") int offset) {
        return ApiResponse.ok(service.list(currentTenantId(), currentUserId(), limit, offset));
    }

    @GetMapping("/resolve")
    public ApiResponse<Map<String, String>> resolve(@RequestParam String url) {
        String id = service.resolveId(currentTenantId(), currentUserId(), url);
        return ApiResponse.ok(id == null ? Map.of() : Map.of("artifactId", id));
    }

    @GetMapping("/{id}")
    public ApiResponse<Artifact> get(@PathVariable String id) {
        return ApiResponse.ok(service.get(currentTenantId(), currentUserId(), id));
    }

    @GetMapping("/{id}/file")
    public ApiResponse<ArtifactFile> file(@PathVariable String id) {
        return ApiResponse.ok(service.file(currentTenantId(), currentUserId(), id));
    }

    public record Register(
            String conversationId,
            String executionId,
            String runId,
            String nodeId,
            String source,
            String slot,
            String title,
            String filename,
            String mimeType,
            String url,
            String appId) {}

    @PostMapping
    public ApiResponse<Artifact> register(@RequestBody Register r) {
        return ApiResponse.ok(service.register(
                currentTenantId(),
                currentUserId(),
                r.conversationId(),
                r.executionId(),
                r.runId(),
                r.nodeId(),
                r.source(),
                r.slot(),
                r.title(),
                r.filename(),
                r.mimeType(),
                r.url(),
                r.appId()));
    }

    @GetMapping("/{id}/url")
    public ApiResponse<Map<String, String>> url(
            @PathVariable String id, @RequestParam(defaultValue = "false") boolean download) {
        return ApiResponse.ok(Map.of("url", service.accessUrl(currentTenantId(), currentUserId(), id, download)));
    }

    @PostMapping("/{id}/retry")
    public ApiResponse<Void> retry(@PathVariable String id) {
        service.retry(currentTenantId(), currentUserId(), id);
        return ApiResponse.ok();
    }
}
