package io.aigoodle.telemetry.client;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DurableBatchExporterTest {
    @TempDir
    Path path;

    List<RunUpdate> updates() {
        List<RunUpdate> updates = new ArrayList<>();
        new DefaultObservationTracer(updates::addAll).start("work", RunType.chain, Map.of(), Map.of("tenant_id", "t"));
        return updates;
    }

    @Test
    void replaysDurableUpdatesAfterRestartAndRemovesOnlyAcknowledgedFiles() {
        var batch = updates();
        var offline = new DurableBatchExporter(
                path,
                u -> {
                    throw new IllegalStateException("offline");
                },
                100,
                1000000,
                100000);
        offline.accept(batch);
        offline.flush();
        assertThat(offline.health().get("pending")).isEqualTo(1);
        assertThat(offline.health().get("failedBatches")).isEqualTo(1L);
        offline.close();
        List<RunUpdate> received = new ArrayList<>();
        try (var restarted = new DurableBatchExporter(path, received::addAll, 100, 1000000, 100000)) {
            restarted.flush();
            assertThat(received).containsExactlyElementsOf(batch);
            assertThat(restarted.health().get("pending")).isEqualTo(0);
        }
    }

    @Test
    void spoolOverflowIsVisibleAndDoesNotCorruptAcceptedData() {
        try (var exporter = new DurableBatchExporter(path, u -> {}, 100, 1, 100000)) {
            assertThatThrownBy(() -> exporter.accept(updates())).isInstanceOf(IllegalStateException.class);
            assertThat(exporter.health().get("rejectedUpdates")).isEqualTo(1L);
            assertThat(exporter.health().get("pending")).isEqualTo(0);
        }
    }

    @Test
    void slowNetworkDoesNotHoldTheCaptureLock() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var exporter = new DurableBatchExporter(
                path,
                u -> {
                    entered.countDown();
                    try {
                        release.await(3, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                },
                100,
                1000000,
                100000)) {
            exporter.accept(updates());
            var flushing = java.util.concurrent.CompletableFuture.runAsync(exporter::flush);
            assertThat(entered.await(1, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var capture = java.util.concurrent.CompletableFuture.runAsync(() -> exporter.accept(updates()));
            try {
                capture.get(1, java.util.concurrent.TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
            flushing.get(2, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    @Test
    void malformedSpoolFileIsQuarantinedWithoutBlockingValidData() throws Exception {
        Files.writeString(path.resolve("broken.json"), "not-json");
        List<RunUpdate> received = new ArrayList<>();
        try (var exporter = new DurableBatchExporter(path, received::addAll, 100, 1000000, 100000)) {
            exporter.accept(updates());
            exporter.flush();
            assertThat(received).hasSize(1);
            assertThat(exporter.health().get("quarantinedUpdates")).isEqualTo(1L);
        }
    }

    @Test
    void sendsHttpBatchWithApiKeyAndRetainsOnServerFailure() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/v1/runs/batch", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("X-Api-Key")).isEqualTo("key");
            assertThat(new String(exchange.getRequestBody().readAllBytes())).contains("updates", "trace_id");
            exchange.sendResponseHeaders(calls.incrementAndGet() == 1 ? 503 : 200, -1);
            exchange.close();
        });
        server.start();
        try (var exporter = new DurableBatchExporter(
                path,
                new HttpObservationSink(
                        "http://127.0.0.1:" + server.getAddress().getPort(), "key"),
                100,
                1000000,
                100000)) {
            exporter.accept(updates());
            exporter.flush();
            assertThat(exporter.health().get("pending")).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }
}
