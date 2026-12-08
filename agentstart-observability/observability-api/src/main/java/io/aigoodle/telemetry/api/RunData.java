package io.aigoodle.telemetry.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.*;

public record RunData(
        UUID id,
        @JsonProperty("trace_id") UUID traceId,
        @JsonProperty("parent_run_id") UUID parentRunId,
        @JsonProperty("dotted_order") String dottedOrder,
        String name,
        @JsonProperty("run_type") RunType runType,
        @JsonProperty("start_time") Instant startTime,
        @JsonProperty("end_time") Instant endTime,
        Map<String, Object> inputs,
        Map<String, Object> outputs,
        Map<String, Object> extra,
        List<String> tags,
        List<RunEvent> events,
        String error) {
    public RunData {
        if (id == null
                || traceId == null
                || name == null
                || name.isBlank()
                || runType == null
                || startTime == null
                || dottedOrder == null) throw new IllegalArgumentException("Missing run identity, type, name or time");
        String[] order = dottedOrder.split("\\.");
        if (order.length > 128 || dottedOrder.length() > 8192)
            throw new IllegalArgumentException("Trace hierarchy is too deep");
        for (String component : order)
            if (!component.matches("[0-9]{8}T[0-9]{12}Z[0-9a-fA-F-]{36}"))
                throw new IllegalArgumentException("Invalid dotted_order");
        if (!order[0].endsWith(traceId.toString())
                || !order[order.length - 1].endsWith(id.toString())
                || (parentRunId == null && order.length != 1)
                || (parentRunId != null
                        && (order.length < 2 || !order[order.length - 2].endsWith(parentRunId.toString()))))
            throw new IllegalArgumentException("Invalid trace hierarchy");
        if (parentRunId == null && !id.equals(traceId))
            throw new IllegalArgumentException("Root ID must equal trace ID");
        if (endTime != null && endTime.isBefore(startTime))
            throw new IllegalArgumentException("end_time precedes start_time");
        inputs = inputs == null ? Map.of() : inputs;
        outputs = outputs == null ? Map.of() : outputs;
        extra = extra == null ? Map.of() : extra;
        tags = tags == null ? List.of() : List.copyOf(tags);
        events = events == null ? List.of() : List.copyOf(events);
    }

    public Map<String, Object> metadata() {
        Object value = extra.get("metadata");
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), v));
            return result;
        }
        return Map.of();
    }

    public String status() {
        Object value = metadata().get("agentstart.status");
        return value == null
                ? (endTime == null ? "running" : error == null ? "success" : "error")
                : String.valueOf(value);
    }
}
