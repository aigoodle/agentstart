package io.aigoodle.telemetry.store;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class JdbcObservationStoreTest {
    JdbcObservationStore store() {
        var source =
                new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL");
        var store = new JdbcObservationStore(new JdbcTemplate(source));
        store.initialize();
        return store;
    }

    @Test
    void supportsOutOfOrderDuplicateUpdatesIsolationPaginationAndFullPayload() {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var run = tracer.start(
                "workflow",
                RunType.chain,
                Map.of("query", "x".repeat(150000)),
                Map.of("tenant_id", "t", "app_id", "app"));
        run.outputs(Map.of("text", "output"));
        run.success();
        store.ingest("t", List.of(updates.getLast()));
        store.ingest("t", updates);
        store.ingest("t", updates);
        var found = store.find("t", run.context().runId()).orElseThrow();
        assertThat(found.endTime()).isNotNull();
        assertThat(found.inputs().get("query")).isEqualTo("x".repeat(150000));
        assertThat(store.find("other", found.id())).isEmpty();
        assertThat(store.query(new RunQuery("t", "app", null, null, null, true, 1, 0))
                        .total())
                .isEqualTo(1);
        assertThat(store.trace("other", found.traceId())).isEmpty();
        assertThatThrownBy(() -> store.ingest("other", updates)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesBatchBeforeWriting() {
        var store = store();
        List<RunUpdate> updates = new ArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        tracer.start("t", RunType.chain, Map.of(), Map.of("tenant_id", "t"));
        tracer.start("wrong", RunType.chain, Map.of(), Map.of("tenant_id", "other"));
        assertThatThrownBy(() -> store.ingest("t", updates)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.query(new RunQuery("t", null, null, null, null, false, 10, 0))
                        .total())
                .isZero();
    }
}
