package io.aigoodle.telemetry.otlp;

import io.aigoodle.telemetry.api.*;
import java.util.*;

/** A single, deterministic read source per tenant prevents duplicates and inconsistent pagination. */
final class OtlpQueries implements ObservationQueryService {
    private final List<OtlpStorageTarget> sources;

    OtlpQueries(List<OtlpStorageTarget> repositories, String selected) {
        if (selected == null || selected.isBlank()) sources = repositories;
        else {
            sources = repositories.stream()
                    .filter(target -> target.name().equals(selected))
                    .toList();
            if (sources.isEmpty())
                throw new IllegalArgumentException("OTLP query-target must be an enabled repository");
        }
    }

    private Optional<OtlpStorageTarget> select(String tenant) {
        return sources.stream().filter(t -> t.accepts(tenant)).findFirst();
    }

    public String source(String tenant) {
        return select(tenant).map(OtlpStorageTarget::type).orElse("none");
    }

    public RunPage query(RunQuery query) {
        return select(query.tenantId())
                .map(t -> t.queries().query(query))
                .orElseGet(() -> new RunPage(List.of(), 0, query.limit(), query.offset()));
    }

    public Optional<RunData> find(String tenant, UUID run) {
        return select(tenant).flatMap(t -> t.queries().find(tenant, run));
    }

    public List<RunData> trace(String tenant, UUID trace) {
        return select(tenant).map(t -> t.queries().trace(tenant, trace)).orElseGet(List::of);
    }
}
