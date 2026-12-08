package io.aigoodle.telemetry.api;

import java.util.List;

public record RunPage(List<RunData> items, long total, int limit, int offset) {}
