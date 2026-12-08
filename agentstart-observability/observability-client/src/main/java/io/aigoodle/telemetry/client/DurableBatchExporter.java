package io.aigoodle.telemetry.client;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Durable per-update spool. A file is removed only after the receiver acknowledges the batch. */
public final class DurableBatchExporter implements ObservationSink, ObservationDeliveryStatus, AutoCloseable {
    private final java.util.concurrent.locks.ReentrantLock exportLock = new java.util.concurrent.locks.ReentrantLock();
    private final java.nio.channels.FileChannel lockChannel;
    private final java.nio.channels.FileLock fileLock;
    private final AtomicLong quarantined = new AtomicLong();
    private final Path directory;
    private final ObservationSink target;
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

    public synchronized void accept(List<RunUpdate> updates) {
        if (closed) throw new IllegalStateException("Exporter is closed");
        try {
            for (var update : updates) {
                byte[] bytes = TelemetryJson.write(update).getBytes(StandardCharsets.UTF_8);
                if (size() + bytes.length > maxBytes) {
                    rejected.incrementAndGet();
                    throw new IllegalStateException("Observation spool is full");
                }
                Path destination = directory.resolve(update.eventId() + ".json");
                if (Files.exists(destination)) continue;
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
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot persist observation spool", e);
        }
    }

    private List<Path> files() throws java.io.IOException {
        try (var stream = Files.list(directory)) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".json"))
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

    public void flush() {
        if (!exportLock.tryLock()) return;
        try {
            if (System.currentTimeMillis() < retryAfter) return;
            List<Path> acceptedFiles = new ArrayList<>();
            List<RunUpdate> updates = new ArrayList<>();
            synchronized (this) {
                for (Path file : files().stream().limit(batchSize).toList()) {
                    try {
                        updates.add(TelemetryJson.read(Files.readString(file), RunUpdate.class));
                        acceptedFiles.add(file);
                    } catch (IllegalArgumentException malformed) {
                        Files.move(
                                file,
                                file.resolveSibling(file.getFileName() + ".invalid"),
                                StandardCopyOption.REPLACE_EXISTING);
                        quarantined.incrementAndGet();
                    }
                }
            }
            if (updates.isEmpty()) return;
            // Never hold the spool monitor across a network request: capture must remain independent of collector
            // latency.
            target.accept(updates);
            synchronized (this) {
                for (Path file : acceptedFiles) Files.deleteIfExists(file);
            }
            lastError = null;
            consecutiveFailures = 0;
            retryAfter = 0;
        } catch (Exception e) {
            failures.incrementAndGet();
            lastError = e.getMessage();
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
            lastError = e.getMessage();
        }
    }

    public synchronized Map<String, Object> health() {
        Map<String, Object> h = new LinkedHashMap<>();
        try {
            h.put("pending", files().size());
            h.put("spoolBytes", size());
        } catch (Exception e) {
            h.put("storageError", e.getMessage());
        }
        h.put("failedBatches", failures.get());
        h.put("rejectedUpdates", rejected.get());
        h.put("lastError", lastError);
        h.put("quarantinedUpdates", quarantined.get());
        return h;
    }

    public void close() {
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
            lastError = e.getMessage();
        }
    }
}
