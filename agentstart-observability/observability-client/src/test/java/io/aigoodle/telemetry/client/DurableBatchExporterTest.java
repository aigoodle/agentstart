package io.aigoodle.telemetry.client;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import io.aigoodle.telemetry.otlp.OtlpSnapshotCodec;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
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
    void quarantinesNonRetryableOtlpRejectionsAndContinuesWithLaterBatches() throws Exception {
        var receiver = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        receiver.createContext("/v1/traces", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(calls.incrementAndGet() == 1 ? 401 : 200, -1);
            }
        });
        receiver.start();
        try (var spool = new DurableBatchExporter(
                path,
                new HttpObservationSink(
                        "http://127.0.0.1:" + receiver.getAddress().getPort(), "test"),
                100,
                1000000,
                60000)) {
            spool.accept(updates());
            spool.flush();
            assertThat(spool.health())
                    .containsEntry("pending", 0)
                    .containsEntry("lastError", "http_401")
                    .containsEntry("droppedSpans", 1L)
                    .containsEntry("quarantinedUpdates", 1L);
            spool.accept(updates());
            spool.flush();
            assertThat(spool.health()).containsEntry("pending", 0).containsEntry("sentSpans", 1L);
            assertThat(calls).hasValue(2);
        } finally {
            receiver.stop(0);
        }
    }

    @Test
    void sendsHttpBatchWithApiKeyAndRetainsOnServerFailure() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        var received = new java.util.concurrent.ConcurrentLinkedQueue<RunUpdate>();
        server.createContext("/v1/traces", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                if ("POST".equals(exchange.getRequestMethod())
                        && "key".equals(headers.getFirst("X-Api-Key"))
                        && "application/x-protobuf".equals(headers.getFirst("Content-Type"))
                        && "application/x-protobuf".equals(headers.getFirst("Accept"))) {
                    received.addAll(
                            OtlpSnapshotCodec.decode(ExportTraceServiceRequest.parseFrom(exchange.getRequestBody())));
                }
                int attempt = calls.incrementAndGet();
                var response = ExportTraceServiceResponse.newBuilder();
                response.getPartialSuccessBuilder()
                        .setRejectedSpans(attempt == 2 ? 1 : 0)
                        .setErrorMessage("private");
                byte[] bytes = attempt == 4 ? new byte[] {0} : response.build().toByteArray();
                exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
                exchange.sendResponseHeaders(attempt == 1 ? 503 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        var sink = new HttpObservationSink(
                "http://127.0.0.1:" + server.getAddress().getPort(), "key");
        var batch = updates();
        try (var exporter = new DurableBatchExporter(path, sink, 100, 1000000, 100000)) {
            exporter.accept(batch);
            exporter.flush();
            assertThat(exporter.health().get("pending")).isEqualTo(1);
            assertThat(received).containsExactlyElementsOf(batch);
            assertThatThrownBy(() -> sink.accept(batch))
                    .isInstanceOfSatisfying(RemoteObservationClient.PartialSuccessException.class, e -> {
                        assertThat(e.rejectedSpans()).isEqualTo(1);
                        assertThat(e.getMessage()).doesNotContain("private");
                    });
            sink.accept(batch); // A warning with zero rejections is an acknowledgement.
            assertThatThrownBy(() -> sink.accept(batch)).hasMessage("Invalid OTLP response");
            assertThat(calls).hasValue(4);
        } finally {
            server.stop(0);
        }
    }
}
