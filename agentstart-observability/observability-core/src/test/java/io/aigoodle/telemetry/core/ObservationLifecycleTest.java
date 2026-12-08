package io.aigoodle.telemetry.core;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.telemetry.api.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class ObservationLifecycleTest {
    @Test
    void createsHierarchyImmutablePayloadAndExactlyOneTerminalState() throws Exception {
        List<RunUpdate> updates = new CopyOnWriteArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("query", "question");
        source.put("apiKey", "hidden");
        var root = tracer.start("workflow", RunType.chain, source, Map.of("tenant_id", "t", "app_id", "app"));
        source.put("query", "mutated");
        try (var scope = ObservationContext.open(root.context())) {
            var task = ObservationContext.wrap((Callable<ObservationRun>) () -> tracer.start(
                    "model",
                    RunType.llm,
                    Map.of("messages", List.of(Map.of("role", "user", "content", "long".repeat(100000)))),
                    Map.of()));
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var child = executor.submit(task).get();
                assertThat(child.context().traceId()).isEqualTo(root.context().traceId());
                child.event("new_token", Map.of());
                child.outputs(Map.of("messages", List.of(Map.of("role", "assistant", "content", "answer"))));
                child.success();
                child.failure(new RuntimeException("late"));
            }
        }
        root.success();
        assertThat(ObservationContext.current()).isNull();
        var roots = updates.stream().filter(u -> u.run().parentRunId() == null).toList();
        assertThat(roots.getLast().run().inputs())
                .containsEntry("query", "question")
                .containsEntry("apiKey", "[REDACTED]");
        var children =
                updates.stream().filter(u -> u.run().parentRunId() != null).toList();
        assertThat(children.getLast().run().status()).isEqualTo("success");
        assertThat(children.getLast().run().parentRunId())
                .isEqualTo(root.context().runId());
        assertThat(children.getLast().run().events()).hasSize(1);
        assertThat(TelemetryJson.read(TelemetryJson.write(children.getLast()), RunUpdate.class))
                .isEqualTo(children.getLast());
    }

    @Test
    void nestedResourcesRetainTraceOwnerAcrossStartAndMetadataUpdates() {
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var parent =
                tracer.start("workflow", RunType.chain, Map.of(), Map.of("tenant_id", "caller", "app_id", "workflow"));
        try (var scope = ObservationContext.open(parent.context())) {
            var child = tracer.start(
                    "shared-agent", RunType.chain, Map.of(), Map.of("tenant_id", "owner", "app_id", "agent"));
            child.metadata(Map.of("app_id", "agent", "tenant_id", "owner"));
            child.success();
            assertThat(updates.getLast().run().metadata())
                    .containsEntry("tenant_id", "caller")
                    .containsEntry("app_id", "workflow")
                    .containsEntry("resource_tenant_id", "owner")
                    .containsEntry("resource_app_id", "agent");
            assertThat(updates.getLast().run().traceId())
                    .isEqualTo(parent.context().traceId());
        }
        parent.success();
    }

    @Test
    void failingExportDoesNotFailExecutionAndDisabledTracerIsSafe() {
        var tracer = new DefaultObservationTracer(batch -> {
            throw new IllegalStateException("offline");
        });
        var run = tracer.start("work", RunType.chain, Map.of(), Map.of());
        run.outputs(Map.of("ok", true));
        run.success();
        assertThat(tracer.exportFailures()).isEqualTo(3);
        ObservationTracer.NOOP.start("none", RunType.chain, Map.of(), Map.of()).success();
    }

    @Test
    void capturesParallelContextsWithoutLeakingScopes() throws Exception {
        List<RunUpdate> updates = new CopyOnWriteArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                final int n = i;
                futures.add(executor.submit(() -> {
                    var parent = tracer.start("p" + n, RunType.chain, Map.of(), Map.of("tenant_id", "t"));
                    try (var scope = ObservationContext.open(parent.context())) {
                        var child = tracer.start("c" + n, RunType.tool, Map.of(), Map.of());
                        child.success();
                    }
                    parent.success();
                    assertThat(ObservationContext.current()).isNull();
                }));
            }
            for (var future : futures) future.get();
        }
        for (var update : updates) {
            if (update.run().parentRunId() != null)
                assertThat(updates)
                        .anyMatch(
                                parent -> parent.run().id().equals(update.run().parentRunId())
                                        && parent.run()
                                                .name()
                                                .substring(1)
                                                .equals(update.run().name().substring(1)));
        }
    }
}
