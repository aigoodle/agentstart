package io.aigoodle.telemetry.api;

import java.util.UUID;

public record RunQuery(
        String tenantId,
        String appId,
        UUID traceId,
        String conversationId,
        String status,
        boolean rootsOnly,
        int limit,
        int offset) {
    public RunQuery {
        if (tenantId == null || tenantId.isBlank() || limit < 1 || limit > 200 || offset < 0)
            throw new IllegalArgumentException("Invalid tenant or pagination");
    }
}
