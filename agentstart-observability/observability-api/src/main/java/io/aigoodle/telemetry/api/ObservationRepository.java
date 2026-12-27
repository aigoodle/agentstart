package io.aigoodle.telemetry.api;

/** Storage ports are downstream of delivery. Do not subscribe them a second time as raw sinks. */
public interface ObservationRepository extends ObservationSink, ObservationQueryService {}
