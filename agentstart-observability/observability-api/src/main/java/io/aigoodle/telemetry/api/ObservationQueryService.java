package io.aigoodle.telemetry.api;

import java.util.*;

public interface ObservationQueryService {
    /** Repository used by the monitoring page for this tenant. */
    default String source(String tenantId) {
        return "local";
    }

    RunPage query(RunQuery query);

    Optional<RunData> find(String tenantId, UUID runId);

    List<RunData> trace(String tenantId, UUID traceId);
}
