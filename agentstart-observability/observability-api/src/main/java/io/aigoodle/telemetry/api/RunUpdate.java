package io.aigoodle.telemetry.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

public record RunUpdate(@JsonProperty("event_id") UUID eventId, long revision, RunData run) {
    public RunUpdate {
        if (eventId == null || revision < 1 || run == null) throw new IllegalArgumentException("Invalid run update");
    }
}
