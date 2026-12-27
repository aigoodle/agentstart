package io.aigoodle.telemetry.store;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.client.TelemetryClientAutoConfiguration;
import io.aigoodle.telemetry.core.*;
import io.aigoodle.telemetry.otlp.*;
import io.opentelemetry.proto.trace.v1.Span;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class OtlpTargetSelectionTest {
    private static final String BASE = "spring-agent.telemetry.otlp.targets.";

    @TempDir
    Path directory;

    private ApplicationContextRunner context() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        TelemetryStoreAutoConfiguration.class,
                        TelemetryAutoConfiguration.class,
                        OtlpAutoConfiguration.class,
                        TelemetryClientAutoConfiguration.class))
                .withBean(
                        DataSource.class,
                        () -> new DriverManagerDataSource(
                                "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""))
                .withPropertyValues(
                        "spring-agent.telemetry.spool-directory=" + directory,
                        "spring-agent.telemetry.flush-interval-millis=75");
    }

    static final class TestTarget implements OtlpTarget {
        private final String name;
        final List<Span> spans = new CopyOnWriteArrayList<>();

        TestTarget(String name) {
            this.name = name;
        }

        public String name() {
            return name;
        }

        public void offer(Span shared, RunUpdate update) {
            if ("unavailable".equals(name)) throw new IllegalStateException("offline");
            spans.add(shared);
        }

        public Map<String, Object> health() {
            return Map.of("name", name);
        }
    }

    @Test
    void localOffLeavesIndependentPluginsAndNoQueryStore() {
        var installed = new TestTarget("host");
        context()
                .withBean("broken", OtlpTarget.class, () -> new TestTarget("unavailable"))
                .withBean("host", OtlpTarget.class, () -> installed)
                .withPropertyValues(BASE + "local.enabled=false")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed().doesNotHaveBean(JdbcObservationStore.class);
                    var tracer = ctx.getBean(ObservationTracer.class);
                    var run = tracer.start(
                            "model", RunType.llm, Map.of("query", "private-question"), Map.of("tenant_id", "t"));
                    run.success();
                    assertThat(installed.spans).hasSize(1);
                    var batch = OtlpSnapshotCodec.batch("svc", installed.spans);
                    assertThat(batch.toString()).doesNotContain("private-question");
                    assertThat(OtlpSnapshotCodec.decode(batch).getFirst().run().id())
                            .isEqualTo(run.context().runId());
                    var queries = ctx.getBean(ObservationQueryService.class);
                    assertThat(queries.source("t")).isEqualTo("none");
                    assertThat(queries.find("t", run.context().runId())).isEmpty();
                    assertThat(ctx.getBean(OtlpRunExporter.class).delivery("t"))
                            .anyMatch(status -> Long.valueOf(1L).equals(status.get("offerFailures")));
                    assertThat(directory.resolve("embedded")).doesNotExist();
                });
    }

    @Test
    void localAndOnlineUseSameIdsWithDifferentPrivacyAndPreserveRunningProgress() {
        var online = new TestTarget("online");
        context()
                .withBean("online", OtlpTarget.class, () -> online)
                .withPropertyValues(BASE + "local.enabled=true", BASE + "local.tenant-ids=t")
                .run(ctx -> {
                    var queries = ctx.getBean(ObservationQueryService.class);
                    var exporter = ctx.getBean(OtlpRunExporter.class);
                    assertThat(queries.source("t")).isEqualTo("local");
                    assertThat(queries.source("other")).isEqualTo("none");
                    assertThat(exporter.delivery("other")).hasSize(1);
                    var run = ctx.getBean(ObservationTracer.class)
                            .start(
                                    "workflow",
                                    RunType.chain,
                                    Map.of("query", "local-only"),
                                    Map.of("tenant_id", "t", "app_id", "a"));
                    var id = run.context().runId();
                    await().untilAsserted(
                                    () -> assertThat(queries.find("t", id)).hasValueSatisfying(row -> {
                                        assertThat(row.status()).isEqualTo("running");
                                        assertThat(row.endTime()).isNull();
                                    }));
                    assertThat(online.spans).isEmpty();
                    run.event("step", Map.of("value", "local-event"));
                    run.success();
                    assertThat(online.spans).hasSize(1);
                    var span = online.spans.getFirst();
                    assertThat(span.toString()).doesNotContain("local-only", "local-event");
                    await().untilAsserted(() -> assertThat(queries.find("t", id))
                            .hasValueSatisfying(row -> {
                                assertThat(row.status()).isEqualTo("success");
                                assertThat(row.inputs()).containsEntry("query", "local-only");
                                assertThat(row.events().getFirst().kwargs()).containsEntry("value", "local-event");
                                assertThat(row.metadata())
                                        .containsEntry(
                                                "otel.span_id",
                                                HexFormat.of()
                                                        .formatHex(
                                                                span.getSpanId().toByteArray()))
                                        .containsEntry(
                                                "otel.trace_id",
                                                HexFormat.of()
                                                        .formatHex(span.getTraceId()
                                                                .toByteArray()));
                            }));
                    assertThat(queries.query(new RunQuery("t", "a", null, null, null, true, 10, 0))
                                    .total())
                            .isEqualTo(1);
                });
    }

    @Test
    void replayLegacyFilesAndRedactOldPayloadWhenCaptureIsDisabled() throws Exception {
        var updates = new ArrayList<RunUpdate>();
        new DefaultObservationTracer(updates::addAll)
                .start("workflow", RunType.chain, Map.of("query", "must-not-return"), Map.of("tenant_id", "t"))
                .success();
        var embedded = Files.createDirectories(directory.resolve("embedded"));
        Path old = embedded.resolve("legacy.json"), current = embedded.resolve("current.otlp");
        Files.writeString(old, TelemetryJson.write(updates.getFirst()));
        Files.write(
                current,
                OtlpSnapshotCodec.encode("old", List.of(updates.getLast())).toByteArray());
        context().withPropertyValues(BASE + "local.capture-content=false").run(ctx -> {
            var queries = ctx.getBean(ObservationQueryService.class);
            await().untilAsserted(() -> {
                assertThat(queries.find("t", updates.getLast().run().id())).hasValueSatisfying(run -> {
                    assertThat(run.status()).isEqualTo("success");
                    assertThat(run.inputs()).isEmpty();
                });
                assertThat(old).doesNotExist();
                assertThat(current).doesNotExist();
            });
        });
    }

    @Test
    void localCapacityFailureDoesNotBlockOtherTargets() {
        var online = new TestTarget("online");
        context()
                .withPropertyValues("spring-agent.telemetry.max-spool-bytes=1")
                .withBean("online", OtlpTarget.class, () -> online)
                .run(ctx -> {
                    ctx.getBean(ObservationTracer.class)
                            .start("run", RunType.chain, Map.of(), Map.of("tenant_id", "t"))
                            .success();
                    assertThat(online.spans).hasSize(1);
                    assertThat(ctx.getBean(OtlpRunExporter.class).delivery("t"))
                            .anyMatch(s -> "local".equals(s.get("name"))
                                    && Long.valueOf(2).equals(s.get("droppedSpans"))
                                    && "spool_full".equals(s.get("lastError")));
                });
    }

    @Test
    void remoteOnlyLegacyConfigurationCanOptBackIntoLocalAlongsideRemote() {
        var legacy = context()
                .withPropertyValues(
                        "spring-agent.telemetry.endpoint=http://127.0.0.1:1", "spring-agent.telemetry.api-key=offline");
        legacy.run(ctx -> {
            assertThat(ctx).doesNotHaveBean(JdbcObservationStore.class);
            assertThat(ctx.getBean(ObservationQueryService.class).source("t")).isEqualTo("agentstart");
        });
        legacy.withPropertyValues(BASE + "local.enabled=true").run(ctx -> {
            assertThat(ctx).hasSingleBean(JdbcObservationStore.class);
            assertThat(ctx.getBean(ObservationQueryService.class).source("t")).isEqualTo("local");
            assertThat(ctx.getBean(OtlpRunExporter.class).delivery("t")).hasSize(2);
        });
    }
}
