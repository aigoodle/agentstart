package io.aigoodle.plugin.codex;

import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.plugin.*;
import io.aigoodle.plugin.codex.CodexJobs.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import org.springframework.core.io.ClassPathResource;

public final class CodexPlugin implements AsyncPlugin {
    private final PluginManifest manifest;
    private final CodexJobs jobs;
    private final CodexAccess access;
    private final ArtifactService artifacts;

    public CodexPlugin(CodexJobs jobs, CodexAccess access, ArtifactService artifacts) throws IOException {
        this.jobs = jobs;
        this.access = access;
        this.artifacts = artifacts;
        manifest = PluginManifests.load(new ClassPathResource("plugins/codex/manifest.yaml"));
    }

    @Override
    public PluginManifest manifest() {
        return manifest;
    }

    @Override
    public PluginResult execute(PluginInvocation invocation, PluginContext context) {
        try {
            Caller caller = access.workflow(context.identity());
            var id = context.identity();
            var inputs = new LinkedHashMap<>(invocation.inputs());
            inputs.put("clientRequestId", CodexAccess.hash(id.executionId()));
            var origin = new Origin(
                    Objects.toString(id.attributes().get("appId"), null),
                    Objects.toString(id.attributes().get("conversationId"), null),
                    id.executionId(),
                    id.runId(),
                    id.nodeId());
            Job job = jobs.create(caller, JsonUtils.convert(inputs, Create.class), origin);
            return report(job, caller);
        } catch (Problem e) {
            return PluginResult.failure(e.code, e.getMessage(), false);
        }
    }

    @Override
    public PluginResult query(PluginInvocation invocation, PluginTask task, PluginContext context) {
        try {
            Caller caller = access.workflow(context.identity());
            return report(jobs.get(caller, task.id()), caller);
        } catch (Problem e) {
            return PluginResult.failure(e.code, e.getMessage(), false);
        }
    }

    @Override
    public PluginResult cancel(PluginInvocation invocation, PluginTask task, PluginContext context) {
        try {
            Job job = jobs.cancel(access.workflow(context.identity()), task.id());
            return PluginResult.success(Map.of("status", job.status()));
        } catch (Problem e) {
            return PluginResult.failure(e.code, e.getMessage(), false);
        }
    }

    private PluginResult report(Job job, Caller caller) {
        return switch (job.status()) {
            case "QUEUED", "RUNNING", "UPLOADING" -> PluginResult.pending(new PluginTask(
                    job.jobId(), Map.of("status", job.status()), Instant.now().plusSeconds(3)));
            case "SUCCEEDED" -> {
                var files = job.result().artifactIds().stream()
                        .map(id -> {
                            var file = artifacts.file(caller.tenant(), caller.owner(), id);
                            return Map.of("artifactId", id, "kind", file.kind(), "url", file.url());
                        })
                        .toList();
                yield PluginResult.success(Map.of("text", job.result().text(), "files", files));
            }
            default -> job.error() == null
                    ? PluginResult.failure("codex_task_stopped", "Codex 任务状态 " + job.status(), false)
                    : PluginResult.failure(job.error().code(), job.error().message(), false);
        };
    }
}
