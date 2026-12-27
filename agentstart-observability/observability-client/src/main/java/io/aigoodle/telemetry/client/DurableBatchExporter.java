package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import io.aigoodle.telemetry.otlp.OtlpSnapshotCodec;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.Span;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/** Durable per-update spool. A file is removed only after the receiver acknowledges the batch. */
public final class DurableBatchExporter implements ObservationSink, ObservationDeliveryStatus, AutoCloseable {
    private final java.util.concurrent.locks.ReentrantLock exportLock = new java.util.concurrent.locks.ReentrantLock();
    private final java.nio.channels.FileChannel lockChannel;
    private final java.nio.channels.FileLock fileLock;
    private final AtomicLong quarantined = new AtomicLong();
    private final Path directory;
    private final BiConsumer<String, ExportTraceServiceRequest> target;
    private final String serviceName;
    private final java.util.function.Predicate<String> acceptsTenant;
    private final boolean capture;
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong partialAcknowledged = new AtomicLong();
    private final int batchSize;
    private final long maxBytes;
    private final ScheduledExecutorService worker;
    private final AtomicLong failures = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();
    private volatile String lastError;
    private volatile boolean closed;
    private long retryAfter;
    private int consecutiveFailures;

    public DurableBatchExporter(
            Path directory, ObservationSink target, int batchSize, long maxBytes, long intervalMillis) {
        this(
                directory,
                "agentstart",
                (tenant, request) -> target.accept(OtlpSnapshotCodec.decode(request)),
                batchSize,
                maxBytes,
                intervalMillis,
                ignored -> true,
                true);
    }

    public DurableBatchExporter(
            Path directory,
            String serviceName,
            BiConsumer<String, ExportTraceServiceRequest> target,
            int batchSize,
            long maxBytes,
            long intervalMillis,
            java.util.function.Predicate<String> acceptsTenant,
            boolean capture) {
        this.acceptsTenant = acceptsTenant;
        this.capture = capture;
        this.serviceName = serviceName;
        this.directory = directory.toAbsolutePath().normalize();
        this.target = target;
        this.batchSize = batchSize;
        this.maxBytes = maxBytes;
        try {
            Files.createDirectories(this.directory);
            lockChannel = FileChannel.open(
                    this.directory.resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            java.nio.channels.FileLock acquired;
            try {
                acquired = lockChannel.tryLock();
            } catch (RuntimeException e) {
                lockChannel.close();
                throw e;
            }
            if (acquired == null) {
                lockChannel.close();
                throw new IllegalStateException("Observation spool is already used by another process");
            }
            fileLock = acquired;
        } catch (Exception e) {
            throw new IllegalArgumentException("Cannot lock observation spool", e);
        }
        worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "observation-export");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(this::flushSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    public void accept(List<RunUpdate> updates) {
        for (var update : updates) enqueue(update.eventId(), OtlpSnapshotCodec.encode(serviceName, List.of(update)));
    }

    /** Persist the wire representation, not a second in-process model. */
    public synchronized void enqueue(UUID eventId, ExportTraceServiceRequest request) {
        if (closed) throw new IllegalStateException("Exporter is closed");
        try {
            Path destination = directory.resolve(eventId + ".otlp");
            if (Files.exists(destination) || Files.exists(directory.resolve(eventId + ".json"))) return;
            byte[] bytes = request.toByteArray();
            if (size() + bytes.length > maxBytes) {
                rejected.incrementAndGet();
                lastError = "spool_full";
                throw new IllegalStateException("Observation spool is full");
            }
            Path tmp = Files.createTempFile(directory, "pending-", ".tmp");
            try {
                try (var channel = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) channel.write(buffer);
                    channel.force(true);
                }
                try {
                    Files.move(tmp, destination, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, destination);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (java.io.IOException e) {
            rejected.incrementAndGet();
            lastError = "spool_write_failed";
            throw new IllegalStateException("Cannot persist observation spool", e);
        }
    }

    private List<Path> files() throws java.io.IOException {
        try (var stream = Files.list(directory)) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".json")
                            || p.getFileName().toString().endsWith(".otlp"))
                    .sorted()
                    .toList();
        }
    }

    private long size() throws java.io.IOException {
        long size = 0;
        try (var all = Files.list(directory)) {
            for (Path p : all.filter(Files::isRegularFile)
                    .filter(file -> !file.getFileName().toString().equals(".lock"))
                    .toList()) size += Files.size(p);
        }
        return size;
    }

    private record Pending(Path file, Span span) {}

    private void quarantine(Path file) throws java.io.IOException {
        Files.move(file, file.resolveSibling(file.getFileName() + ".invalid"), StandardCopyOption.REPLACE_EXISTING);
        quarantined.incrementAndGet();
    }

    public void flush() {
        if (!exportLock.tryLock()) return;
        try {
            if (System.currentTimeMillis() < retryAfter) return;
            Map<String, List<Pending>> groups = new LinkedHashMap<>();
            List<Path> files;
            synchronized (this) {
                files = files().stream().limit(batchSize).toList();
            }
            long bytes = 0;
            for (Path file : files) {
                long length = Files.size(file);
                if (!groups.isEmpty() && bytes + length > 12_000_000) break;
                try {
                    var request = file.toString().endsWith(".json")
                            ? OtlpSnapshotCodec.encode(
                                    serviceName, List.of(TelemetryJson.read(Files.readString(file), RunUpdate.class)))
                            : ExportTraceServiceRequest.parseFrom(Files.readAllBytes(file));
                    var updates = OtlpSnapshotCodec.decode(request);
                    if (updates.size() != 1) throw new IllegalArgumentException("One snapshot per spool file");
                    String tenant =
                            Objects.toString(updates.getFirst().run().metadata().get("tenant_id"), "");
                    // Reapply current privacy and tenant configuration even for files written by older releases.
                    if (!acceptsTenant.test(tenant)) throw new IllegalArgumentException("Tenant not accepted");
                    Span span = capture
                            ? request.getResourceSpans(0).getScopeSpans(0).getSpans(0)
                            : OtlpSnapshotCodec.shared(updates.getFirst());
                    groups.computeIfAbsent(tenant, ignored -> new ArrayList<>()).add(new Pending(file, span));
                    bytes += length;
                } catch (IllegalArgumentException | com.google.protobuf.InvalidProtocolBufferException malformed) {
                    synchronized (this) {
                        quarantine(file);
                    }
                }
            }
            if (groups.isEmpty()) return;
            String rejection = null;
            for (var group : groups.entrySet()) {
                var batch = group.getValue();
                try {
                    target.accept(
                            group.getKey(),
                            OtlpSnapshotCodec.batch(
                                    serviceName,
                                    batch.stream().map(Pending::span).toList()));
                    sent.addAndGet(batch.size());
                    synchronized (this) {
                        for (var item : batch) Files.deleteIfExists(item.file());
                    }
                } catch (RemoteObservationClient.PartialSuccessException rejectedBatch) {
                    // OTLP does not identify rejected spans. Keep the original files for investigation, never replay
                    // them.
                    long count = Math.min(batch.size(), rejectedBatch.rejectedSpans());
                    partialAcknowledged.addAndGet(batch.size() - count);
                    sent.addAndGet(batch.size() - count);
                    failures.incrementAndGet();
                    rejection = "partial_success";
                    synchronized (this) {
                        for (var item : batch) quarantine(item.file());
                    }
                } catch (RemoteObservationClient.RejectedBatchException rejectedBatch) {
                    failures.incrementAndGet();
                    rejection = "http_" + rejectedBatch.status();
                    synchronized (this) {
                        for (var item : batch) quarantine(item.file());
                    }
                }
            }
            lastError = rejection;
            consecutiveFailures = 0;
            retryAfter = 0;
        } catch (Exception e) {
            failures.incrementAndGet();
            lastError = "delivery_failed";
            retryAfter =
                    System.currentTimeMillis() + Math.min(30000, 250L * (1L << Math.min(7, consecutiveFailures++)));
        } finally {
            exportLock.unlock();
        }
    }

    private void flushSafely() {
        try {
            flush();
        } catch (RuntimeException e) {
            failures.incrementAndGet();
            lastError = "delivery_failed";
        }
    }

    public synchronized Map<String, Object> health() {
        Map<String, Object> h = new LinkedHashMap<>();
        try {
            h.put("pending", files().size());
            h.put("spoolBytes", size());
        } catch (Exception e) {
            h.put("storageError", "spool_read_failed");
        }
        h.putIfAbsent("pending", 0);
        h.put("sentSpans", sent.get());
        h.put("droppedSpans", rejected.get() + quarantined.get() - partialAcknowledged.get());
        h.put("failedBatches", failures.get());
        h.put("rejectedUpdates", rejected.get());
        h.put("lastError", lastError);
        h.put("quarantinedUpdates", quarantined.get());
        return h;
    }

    public void close() {
        if (closed) return;
        closed = true;
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        flushSafely();
        try {
            fileLock.release();
            lockChannel.close();
        } catch (java.io.IOException e) {
            lastError = "delivery_failed";
        }
    }
}
