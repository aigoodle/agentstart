package io.aigoodle.telemetry.otlp;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.client.DurableBatchExporter;
import io.aigoodle.telemetry.core.TelemetryProperties;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.Span;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiConsumer;

/** Durable OTLP destination for the embedded store or a self-hosted AgentStart receiver. */
public final class OtlpStorageTarget implements OtlpTarget, AutoCloseable {
    private final String name;
    private final String type;
    private final String serviceName;
    private final OtlpProperties.Target config;
    private final boolean capture;
    private final DurableBatchExporter spool;
    private final ObservationQueryService queries;

    public OtlpStorageTarget(
            String name,
            String type,
            Path directory,
            OtlpProperties properties,
            TelemetryProperties telemetry,
            ObservationQueryService queries,
            boolean defaultCapture,
            BiConsumer<String, ExportTraceServiceRequest> ingest) {
        this.name = name;
        this.type = type;
        this.queries = queries;
        this.serviceName = properties.serviceName();
        this.config = properties.targets().get(name);
        this.capture = config == null ? defaultCapture : config.capture(defaultCapture);
        this.spool = new DurableBatchExporter(
                directory,
                serviceName,
                ingest,
                telemetry.getBatchSize(),
                telemetry.getMaxSpoolBytes(),
                telemetry.getFlushIntervalMillis(),
                this::accepts,
                capture);
    }

    public String name() {
        return name;
    }

    String type() {
        return type;
    }

    ObservationQueryService queries() {
        return queries;
    }

    public boolean revisions() {
        return true;
    }

    public boolean accepts(String tenant) {
        return tenant != null && !tenant.isBlank() && (config == null || config.accepts(tenant));
    }

    public void offer(Span shared, RunUpdate update) {
        Span snapshot = OtlpSnapshotCodec.snapshot(shared, update, capture);
        spool.enqueue(update.eventId(), OtlpSnapshotCodec.batch(serviceName, List.of(snapshot)));
    }

    public Map<String, Object> health() {
        var status = new LinkedHashMap<>(spool.health());
        status.put("name", name);
        status.put("type", type);

        if (status.get("lastError") == null) status.remove("lastError");
        return status;
    }

    public void close() {
        spool.close();
    }
}
