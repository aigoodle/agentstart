package io.aigoodle.telemetry.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.aigoodle.telemetry.api.ObservationQueryService;
import io.aigoodle.telemetry.api.ObservationTracer;
import io.aigoodle.telemetry.api.RunType;
import io.aigoodle.telemetry.client.TelemetryClientAutoConfiguration;
import io.aigoodle.telemetry.core.TelemetryAutoConfiguration;
import io.aigoodle.telemetry.otlp.OtlpAutoConfiguration;
import io.aigoodle.telemetry.otlp.OtlpRunExporter;
import io.aigoodle.telemetry.store.JdbcObservationStore;
import io.aigoodle.telemetry.store.TelemetryStoreAutoConfiguration;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:fanout-receiver;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
            "observability.collector.api-key=mirror-test-key",
            "observability.collector.tenant-id=fanout-tenant",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/fanout-receiver-${random.uuid}"
        })
class OtlpFanoutE2eTest {
    private static final String TENANT = "fanout-tenant";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcObservationStore receiver;

    @TempDir
    Path spool;

    @Test
    void oneRunReachesBothRepositoriesAndQueriesUseTheMirror() {
        var host = new DriverManagerDataSource(
                "jdbc:h2:mem:fanout-host-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
        new ApplicationContextRunner()
                .withBean(DataSource.class, () -> host)
                .withConfiguration(AutoConfigurations.of(
                        TelemetryStoreAutoConfiguration.class,
                        TelemetryClientAutoConfiguration.class,
                        OtlpAutoConfiguration.class,
                        TelemetryAutoConfiguration.class))
                .withPropertyValues(
                        "spring-agent.telemetry.spool-directory=" + spool,
                        "spring-agent.telemetry.flush-interval-millis=75",
                        "spring-agent.telemetry.otlp.targets.local.enabled=true",
                        "spring-agent.telemetry.otlp.targets.mirror.enabled=true",
                        "spring-agent.telemetry.otlp.targets.mirror.type=agentstart",
                        "spring-agent.telemetry.otlp.targets.mirror.traces-endpoint=http://127.0.0.1:" + port
                                + "/v1/traces",
                        "spring-agent.telemetry.otlp.targets.mirror.api-key=mirror-test-key",
                        "spring-agent.telemetry.otlp.targets.mirror.capture-content=true",
                        "spring-agent.telemetry.otlp.query-target=mirror")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    var local = ctx.getBean(JdbcObservationStore.class);
                    var queries = ctx.getBean(ObservationQueryService.class);
                    var exporter = ctx.getBean(OtlpRunExporter.class);
                    assertThat(queries.source(TENANT)).isEqualTo("agentstart");

                    var run = ctx.getBean(ObservationTracer.class)
                            .start("fanout", RunType.chain, Map.of("input", "question"), Map.of("tenant_id", TENANT));
                    run.outputs(Map.of("answer", "result"));
                    run.success();

                    var traceId = run.context().traceId();
                    var runId = run.context().runId();
                    await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                        for (var repository : List.of(local, receiver)) {
                            assertThat(repository.trace(TENANT, traceId))
                                    .singleElement()
                                    .satisfies(stored -> {
                                        assertThat(stored.id()).isEqualTo(runId);
                                        assertThat(stored.traceId()).isEqualTo(traceId);
                                        assertThat(stored.status()).isEqualTo("success");
                                        assertThat(stored.outputs()).containsEntry("answer", "result");
                                    });
                        }
                        var delivery = exporter.delivery(TENANT);
                        assertThat(delivery)
                                .extracting(target -> target.get("name"))
                                .containsExactlyInAnyOrder("local", "mirror");
                        // The start, output and completion snapshots must each be acknowledged only once.
                        assertThat(delivery).allSatisfy(target -> assertThat(target)
                                .containsEntry("pending", 0)
                                .containsEntry("sentSpans", 3L)
                                .containsEntry("failedBatches", 0L));
                    });
                    assertThat(queries.find(TENANT, runId)).isEqualTo(receiver.find(TENANT, runId));
                });
    }
}
