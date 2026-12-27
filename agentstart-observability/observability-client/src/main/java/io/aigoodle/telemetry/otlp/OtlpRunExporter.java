package io.aigoodle.telemetry.otlp;

import io.aigoodle.telemetry.api.CompletedRunExporter;
import io.aigoodle.telemetry.api.RunData;
import io.aigoodle.telemetry.api.RunUpdate;
import io.aigoodle.telemetry.client.RemoteObservationClient;
import io.aigoodle.telemetry.core.TelemetryProperties;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.trace.v1.Span;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** An independent bounded worker per destination. Local persistence and remote export never acknowledge each other. */
public final class OtlpRunExporter implements CompletedRunExporter, AutoCloseable {
    private final List<OtlpTarget> targets;
    private final List<Worker> workers = new ArrayList<>();
    private final List<OtlpStorageTarget> owned = new ArrayList<>();
    private final Map<String, AtomicLong> errors = new ConcurrentHashMap<>();

    OtlpRunExporter(OtlpProperties properties, TelemetryProperties telemetry, List<OtlpTarget> installed) {
        var all = new LinkedHashMap<String, OtlpTarget>();
        for (var target : installed) register(all, target);
        try {
            properties.targets().forEach((name, target) -> {
                if (!Boolean.TRUE.equals(target.enabled())) return;
                validateName(name);
                var kind = target.kind(name);
                if (kind == OtlpProperties.Type.LOCAL) {
                    if (!"local".equals(name) || !all.containsKey(name))
                        throw new IllegalArgumentException(
                                "The local OTLP target requires the embedded observation store");
                    return;
                }
                if (kind == OtlpProperties.Type.AGENTSTART) {
                    if ("agentstart".equals(name) && all.containsKey(name)) {
                        if (target.tracesEndpoint() != null
                                && !target.tracesEndpoint().isBlank())
                            throw new IllegalArgumentException("Configure only one endpoint for the agentstart target");
                        return;
                    }
                    var remote = remote(name, target, properties, telemetry);
                    owned.add(remote);
                    register(all, remote);
                    return;
                }
                var destination = OtlpDestination.of(target);
                destination.request();
                var worker = new Worker(
                        name, destination, properties, telemetry.getBatchSize(), telemetry.getFlushIntervalMillis());
                workers.add(worker);
                register(all, worker);
            });
            targets = List.copyOf(all.values());
        } catch (RuntimeException invalid) {
            close();
            throw invalid;
        }
    }

    private static OtlpStorageTarget remote(
            String name, OtlpProperties.Target config, OtlpProperties otlp, TelemetryProperties telemetry) {
        String address = config.tracesEndpoint();
        if (address == null
                || !address.endsWith("/v1/traces")
                || config.apiKey() == null
                || config.apiKey().isBlank()
                || !config.headers().isEmpty())
            throw new IllegalArgumentException(
                    "Self-hosted OTLP targets require traces-endpoint ending in /v1/traces and api-key");
        URI uri = URI.create(address);
        if (uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null
                || !("https".equals(uri.getScheme())
                        || ("http".equals(uri.getScheme())
                                && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost()))))
            throw new IllegalArgumentException("Use HTTPS for self-hosted OTLP targets");
        String base = address.substring(0, address.length() - "/v1/traces".length());
        var client = new RemoteObservationClient(base, config.apiKey(), Map.of());
        var spool = Path.of(telemetry.getSpoolDirectory()).resolve("targets").resolve(name);
        return new OtlpStorageTarget(name, "agentstart", spool, otlp, telemetry, client, false, client::sendOtlp);
    }

    private static void validateName(String name) {
        if (name == null || !name.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,63}"))
            throw new IllegalArgumentException("Invalid OTLP target name");
    }

    private static void register(Map<String, OtlpTarget> targets, OtlpTarget target) {
        validateName(target.name());
        if (targets.putIfAbsent(target.name(), target) != null)
            throw new IllegalArgumentException("Duplicate OTLP target");
    }

    List<OtlpStorageTarget> repositories() {
        return targets.stream()
                .filter(OtlpStorageTarget.class::isInstance)
                .map(OtlpStorageTarget.class::cast)
                .sorted(Comparator.comparing(t -> !"local".equals(t.type())))
                .toList();
    }

    @Override
    public boolean enabled() {
        return !targets.isEmpty();
    }

    @Override
    public void export(RunData run) {
        if (run.endTime() != null) onUpdate(new RunUpdate(UUID.randomUUID(), 1L, run));
    }

    @Override
    public void onUpdate(RunUpdate update) {
        RunData run = update.run();
        String tenant = Objects.toString(run.metadata().get("tenant_id"), null);
        Span shared = null;
        for (var target : targets) {
            try {
                if ((run.endTime() == null && !target.revisions()) || !target.accepts(tenant)) continue;
                if (shared == null) shared = OtlpSnapshotCodec.shared(update);
                target.offer(shared, update);
            } catch (RuntimeException unavailable) {
                errors.computeIfAbsent(target.name(), ignored -> new AtomicLong())
                        .incrementAndGet();
            }
        }
    }

    @Override
    public List<Map<String, Object>> delivery(String tenant) {
        var states = new ArrayList<Map<String, Object>>();
        for (var target : targets) {
            try {
                if (!target.accepts(tenant)) continue;
                var status = new LinkedHashMap<>(target.health());
                var count = errors.get(target.name());
                if (count != null) status.put("offerFailures", count.get());
                states.add(status);
            } catch (RuntimeException unavailable) {
                // An unhealthy plugin must not prevent inspection of other targets.
                errors.computeIfAbsent(target.name(), ignored -> new AtomicLong())
                        .incrementAndGet();
            }
        }
        return List.copyOf(states);
    }

    @Override
    public void close() {
        workers.forEach(Worker::stop);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        workers.forEach(w -> w.await(deadline));
        owned.forEach(OtlpStorageTarget::close);
    }

    private static final class Worker implements OtlpTarget {
        private final OtlpDestination destination;
        private final String name;
        private final BlockingQueue<Span> queue;
        private final AtomicLong failed = new AtomicLong();
        private final AtomicLong sent = new AtomicLong();
        private final AtomicLong dropped = new AtomicLong();
        private final AtomicLong pending = new AtomicLong();
        private volatile String lastError;
        private final int batchSize;
        private final String serviceName;
        private final Duration timeout;
        private final ScheduledExecutorService executor;
        private boolean closed;

        Worker(String name, OtlpDestination destination, OtlpProperties config, int batchSize, long interval) {
            this.name = name;
            this.destination = destination;
            this.serviceName = config.serviceName();
            this.batchSize = batchSize;
            this.timeout = Duration.ofMillis(config.timeoutMillis());
            this.queue = new ArrayBlockingQueue<>(config.queueCapacity());
            this.executor = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofVirtual().name("otlp-" + name).factory());
            executor.scheduleWithFixedDelay(this::flush, interval, interval, TimeUnit.MILLISECONDS);
        }

        private volatile HttpClient client;

        public String name() {
            return name;
        }

        public boolean accepts(String tenant) {
            return destination.config.accepts(tenant);
        }

        public void offer(Span shared, RunUpdate update) {
            try {
                Span span = OtlpSpans.external(shared, update.run(), destination);
                synchronized (this) {
                    pending.incrementAndGet();
                    if (closed || span.getSerializedSize() > 65536 || !queue.offer(span)) {
                        pending.decrementAndGet();
                        dropped.incrementAndGet();
                        lastError = "queue_full_or_oversize";
                    }
                }
            } catch (RuntimeException mappingFailure) {
                dropped.incrementAndGet();
                lastError = "mapping_error";
            }
        }

        private void flush() {
            // Bound each sweep even if producers continuously enqueue new spans.
            int remaining = queue.size();
            while (remaining > 0 && !Thread.currentThread().isInterrupted()) {
                List<Span> batch = new ArrayList<>();
                int bytes = 0;
                while (remaining > 0 && batch.size() < batchSize && bytes < 3_900_000) {
                    Span span = queue.poll();
                    if (span == null) return;
                    batch.add(span);
                    bytes += span.getSerializedSize();
                    remaining--;
                }
                try {
                    int rejected = transmit(batch);
                    sent.addAndGet(batch.size() - rejected);
                    if (rejected > 0) failure(rejected, "partial_success");
                    else lastError = null;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    failure(batch.size(), "interrupted");
                } catch (DeliveryFailure failure) {
                    failure(batch.size(), failure.getMessage());
                } catch (RuntimeException error) {
                    failure(batch.size(), "export_error");
                } finally {
                    pending.addAndGet(-batch.size());
                }
            }
        }

        private int transmit(List<Span> batch) throws InterruptedException {
            if (client == null)
                client = HttpClient.newBuilder().connectTimeout(timeout).build();
            var request = destination
                    .request()
                    .timeout(timeout)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(OtlpSpans.batch(serviceName, batch)))
                    .build();
            for (int attempt = 0; ; attempt++) {
                long delay = 250L << attempt;
                try {
                    var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                    int status = response.statusCode();
                    if (status == 200) {
                        // A partial success must not be retried, including a warning with zero rejections.
                        var result = ExportTraceServiceResponse.parseFrom(response.body());
                        long rejected = result.getPartialSuccess().getRejectedSpans();
                        return (int) Math.max(0, Math.min(rejected, batch.size()));
                    }
                    if (attempt == 2 || !Set.of(429, 502, 503, 504).contains(status))
                        throw new DeliveryFailure("http_" + status);
                    var retry = response.headers().firstValue("Retry-After").orElse("");
                    if (retry.matches("[0-9]{1,6}")) {
                        long wait = Long.parseLong(retry) * 1000;
                        if (wait > 30000) throw new DeliveryFailure("http_" + status);
                        delay = Math.max(delay, wait);
                    }
                } catch (com.google.protobuf.InvalidProtocolBufferException e) {
                    throw new DeliveryFailure("invalid_response");
                } catch (IOException unavailable) {
                    if (attempt == 2) throw new DeliveryFailure("transport_error");
                }
                Thread.sleep(delay + ThreadLocalRandom.current().nextLong(100));
            }
        }

        private void failure(int count, String reason) {
            dropped.addAndGet(count);
            failed.incrementAndGet();
            lastError = reason;
        }

        public Map<String, Object> health() {
            var h = new LinkedHashMap<String, Object>();
            h.put("name", name);
            h.put("type", destination.config.kind(name).name().toLowerCase(Locale.ROOT));
            h.put("pending", pending.get());
            h.put("failedBatches", failed.get());
            h.put("sentSpans", sent.get());
            h.put("droppedSpans", dropped.get());
            if (lastError != null) h.put("lastError", lastError);
            return h;
        }

        synchronized void stop() {
            if (closed) return;
            closed = true;
            executor.execute(this::flush);
            executor.shutdown();
        }

        void await(long deadline) {
            try {
                if (!executor.awaitTermination(deadline - System.nanoTime(), TimeUnit.NANOSECONDS))
                    executor.shutdownNow();
            } catch (InterruptedException interrupt) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            } finally {
                // Once closed no new spans can be queued. The active batch accounts for itself.
                int abandoned = queue.drainTo(new ArrayList<>());
                if (abandoned > 0) {
                    pending.addAndGet(-abandoned);
                    dropped.addAndGet(abandoned);
                    lastError = "shutdown_timeout";
                }
                if (client != null) client.shutdownNow();
            }
        }
    }

    private static final class DeliveryFailure extends RuntimeException {
        DeliveryFailure(String code) {
            super(code);
        }
    }
}
