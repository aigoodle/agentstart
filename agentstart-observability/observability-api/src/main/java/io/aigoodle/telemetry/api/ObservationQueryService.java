package io.aigoodle.telemetry.api;

import java.util.*;

public interface ObservationQueryService {
    RunPage query(RunQuery query);

    Optional<RunData> find(String tenantId, UUID runId);

    List<RunData> trace(String tenantId, UUID traceId);
}
