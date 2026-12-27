package io.aigoodle.telemetry.api;

import java.util.List;
import java.util.Map;

/** Independent, non-blocking subscribers to final snapshots. No transport dependency in the API. */
@FunctionalInterface
public interface CompletedRunExporter {
    void export(RunData run);

    /** Revision-aware fan-out can also serve running snapshots. Classic subscribers only see final runs. */
    default void onUpdate(RunUpdate update) {
        if (update.run().endTime() != null) export(update.run());
    }

    /** Inactive destinations must not turn on tracing when no local sink is installed. */
    default boolean enabled() {
        return true;
    }

    /** Public counters only, filtered to destinations visible to this tenant. */
    default List<Map<String, Object>> delivery(String tenantId) {
        return List.of();
    }
}
