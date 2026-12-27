package io.aigoodle.telemetry.core;

import io.aigoodle.telemetry.api.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Reports snapshots best-effort; no exporter error is allowed to affect application execution. */
public final class DefaultObservationTracer implements ObservationTracer {
    private static final DateTimeFormatter ORDER =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSSSSS'Z'").withZone(ZoneOffset.UTC);
    private final ObservationSink sink;
    private final List<CompletedRunExporter> subscribers;
    private final PayloadPolicy policy = new PayloadPolicy();
    private final AtomicLong failures = new AtomicLong();

    public DefaultObservationTracer(ObservationSink sink) {
        this(sink, List.of());
    }

    DefaultObservationTracer(ObservationSink sink, List<CompletedRunExporter> subscribers) {
        this.sink = Objects.requireNonNull(sink);
        this.subscribers = List.copyOf(subscribers);
    }

    public long exportFailures() {
        return failures.get();
    }

    public ObservationRun start(String name, RunType type, Map<String, Object> inputs, Map<String, Object> metadata) {
        try {
            return new Active(name, type, inputs, metadata);
        } catch (RuntimeException error) {
            failures.incrementAndGet();
            return ObservationRun.NOOP;
        }
    }

    private void publish(RunUpdate update) {
        try {
            sink.accept(List.of(update));
        } catch (RuntimeException error) {
            failures.incrementAndGet();
        }
        for (var subscriber : subscribers) {
            try {
                subscriber.onUpdate(update);
            } catch (RuntimeException unavailable) {
                failures.incrementAndGet();
            }
        }
    }

    private final class Active implements ObservationRun {
        private final UUID id = uuid7();
        private final Instant started = Instant.now();
        private final UUID traceId;
        private final UUID parentId;
        private final String dotted;
        private final String name;
        private final RunType type;
        private Map<String, Object> inputs;
        private Map<String, Object> parameters = Map.of();
        private Map<String, Object> outputs = Map.of();
        private final Map<String, Object> metadata = new LinkedHashMap<>();
        private final List<RunEvent> events = new ArrayList<>();
        private long revision;
        private Instant ended;
        private String error;

        Active(String name, RunType type, Map<String, Object> inputs, Map<String, Object> metadata) {
            this.name = name;
            this.type = type;
            TraceContext parent = ObservationContext.current();
            parentId = parent == null ? null : parent.runId();
            traceId = parent == null ? id : parent.traceId();
            dotted = (parent == null ? "" : parent.dottedOrder() + ".") + ORDER.format(started) + id;
            if (parent != null) this.metadata.putAll(parent.metadata());
            mergeMetadata(metadata);
            this.metadata.put("agentstart.status", "running");
            this.inputs = policy.snapshot(inputs);
            send();
        }

        public synchronized TraceContext context() {
            return new TraceContext(id, traceId, dotted, metadata);
        }

        public synchronized void inputs(Map<String, Object> v) {
            if (ended == null) {
                inputs = policy.snapshot(v);
                send();
            }
        }

        public synchronized void outputs(Map<String, Object> v) {
            if (ended == null) {
                outputs = policy.snapshot(v);
                send();
            }
        }

        public synchronized void parameters(Map<String, Object> values) {
            if (ended == null) {
                parameters = policy.snapshot(values);
                send();
            }
        }

        public synchronized void metadata(Map<String, Object> v) {
            if (ended == null) {
                mergeMetadata(v);
                send();
            }
        }

        // All descendants retain the trace owner's identity; nested resources may have their own owner.
        private void mergeMetadata(Map<String, Object> values) {
            if (values == null) return;
            policy.snapshot(values).forEach((key, value) -> {
                if (value == null) return;
                if ((key.equals("tenant_id") || key.equals("app_id"))
                        && metadata.containsKey(key)
                        && !Objects.equals(metadata.get(key), value)) {
                    metadata.put("resource_" + key, value);
                } else metadata.put(key, value);
            });
        }

        public synchronized void event(String name, Map<String, Object> data) {
            if (ended == null) {
                events.add(new RunEvent(name, Instant.now(), policy.snapshot(data)));
                send();
            }
        }

        public synchronized void end(String status, String error) {
            if (ended != null) return;
            ended = Instant.now();
            metadata.put("agentstart.status", status);
            this.error = error;
            send();
        }

        private void send() {
            var run = new RunData(
                    id,
                    traceId,
                    parentId,
                    dotted,
                    name,
                    type,
                    started,
                    ended,
                    inputs,
                    outputs,
                    Map.of("metadata", policy.snapshot(metadata), "invocation_params", parameters),
                    List.of(),
                    List.copyOf(events),
                    error);
            publish(new RunUpdate(UUID.randomUUID(), ++revision, run));
        }
    }

    public static UUID uuid7() {
        long now = System.currentTimeMillis();
        UUID random = UUID.randomUUID();
        return new UUID(
                (now << 16) | 0x7000 | (random.getMostSignificantBits() & 0xfff),
                0x8000000000000000L | (random.getLeastSignificantBits() & 0x3fffffffffffffffL));
    }
}
