package io.aigoodle.telemetry.server;

import com.google.rpc.Code;
import com.google.rpc.Status;
import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.store.JdbcObservationStore;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ContentTooLargeException;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@RestController
@EnableConfigurationProperties(CollectorProperties.class)
public class CollectorController {
    private static final MediaType PROTOBUF = MediaType.parseMediaType("application/x-protobuf");
    private static final int MAX_TRACE_BYTES = 16 * 1024 * 1024;
    private final JdbcObservationStore store;
    private final CollectorProperties keys;

    public CollectorController(JdbcObservationStore store, CollectorProperties keys) {
        this.store = store;
        this.keys = keys;
    }

    public record Batch(List<RunUpdate> updates) {}

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }

    @PostMapping("/v1/runs/batch")
    public reactor.core.publisher.Mono<Map<String, Object>> ingest(
            @RequestHeader(value = "X-Api-Key", required = false) String key, @RequestBody Batch batch) {
        String tenant = tenant(key);
        return reactor.core.publisher.Mono.fromCallable(() -> {
                    store.ingest(tenant, batch.updates());
                    return java.util.Map.<String, Object>of(
                            "accepted", batch.updates().size());
                })
                .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    @PostMapping("/v1/traces")
    public Mono<ResponseEntity<byte[]>> ingestTraces(
            @RequestHeader HttpHeaders headers, @RequestBody(required = false) Mono<byte[]> body) {
        var credentials = headers.getOrEmpty("X-Api-Key");
        String tenant = credentials.size() == 1 ? keys.authenticate(credentials.getFirst()) : null;
        if (tenant == null || tenant.isBlank())
            return Mono.just(error(HttpStatus.UNAUTHORIZED, Code.UNAUTHENTICATED, "Invalid collector API key"));
        var encodings = headers.getOrEmpty(HttpHeaders.CONTENT_ENCODING);
        boolean gzip = encodings.size() == 1 && "gzip".equalsIgnoreCase(encodings.getFirst());
        boolean identity =
                encodings.isEmpty() || (encodings.size() == 1 && "identity".equalsIgnoreCase(encodings.getFirst()));
        if (!PROTOBUF.includes(headers.getContentType()) || !(identity || gzip))
            return Mono.just(error(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    Code.INVALID_ARGUMENT,
                    "Expected OTLP Protobuf with identity or gzip encoding"));

        // Authenticate before consuming the body. Decompression, protobuf parsing and JDBC stay off the event loop.
        return body.defaultIfEmpty(new byte[0])
                .publishOn(Schedulers.boundedElastic())
                .map(bytes -> ingestTraces(tenant, bytes, gzip))
                .onErrorResume(ContentTooLargeException.class, ignored -> Mono.just(tooLarge()))
                .onErrorResume(DataBufferLimitException.class, ignored -> Mono.just(tooLarge()));
    }

    private ResponseEntity<byte[]> ingestTraces(String tenant, byte[] bytes, boolean gzip) {
        try {
            if (bytes.length > MAX_TRACE_BYTES) return tooLarge();
            if (gzip) {
                try (var input = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                    bytes = input.readNBytes(MAX_TRACE_BYTES + 1);
                    if (bytes.length > MAX_TRACE_BYTES) return tooLarge();
                }
            }
            store.ingestOtlp(tenant, ExportTraceServiceRequest.parseFrom(bytes));
            return ResponseEntity.ok()
                    .contentType(PROTOBUF)
                    .body(ExportTraceServiceResponse.getDefaultInstance().toByteArray());
        } catch (IOException | IllegalArgumentException invalid) {
            return error(HttpStatus.BAD_REQUEST, Code.INVALID_ARGUMENT, "Invalid OTLP trace batch");
        } catch (RuntimeException unavailable) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, Code.UNAVAILABLE, "Trace storage unavailable");
        }
    }

    private static ResponseEntity<byte[]> tooLarge() {
        return error(HttpStatus.CONTENT_TOO_LARGE, Code.RESOURCE_EXHAUSTED, "Trace batch too large");
    }

    private static ResponseEntity<byte[]> error(HttpStatus status, Code code, String message) {
        return ResponseEntity.status(status)
                .contentType(PROTOBUF)
                .body(Status.newBuilder()
                        .setCode(code.getNumber())
                        .setMessage(message)
                        .build()
                        .toByteArray());
    }

    @GetMapping("/v1/traces")
    public reactor.core.publisher.Mono<RunPage> list(
            @RequestHeader(value = "X-Api-Key", required = false) String key,
            @RequestParam(value = "app_id", required = false) String app,
            @RequestParam(value = "conversation_id", required = false) String conversation,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        String tenant = tenant(key);
        return reactor.core.publisher.Mono.fromCallable(
                        () -> store.query(new RunQuery(tenant, app, null, conversation, status, true, limit, offset)))
                .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    @GetMapping("/v1/traces/{id}")
    public reactor.core.publisher.Mono<List<RunData>> trace(
            @RequestHeader(value = "X-Api-Key", required = false) String key, @PathVariable UUID id) {
        String tenant = tenant(key);
        return reactor.core.publisher.Mono.fromCallable(() -> store.trace(tenant, id))
                .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    @GetMapping("/v1/runs/{id}")
    public reactor.core.publisher.Mono<RunData> find(
            @RequestHeader(value = "X-Api-Key", required = false) String key, @PathVariable UUID id) {
        String tenant = tenant(key);
        return reactor.core.publisher.Mono.fromCallable(() ->
                        store.find(tenant, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)))
                .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
    }

    private String tenant(String key) {
        String tenant = keys.authenticate(key);
        if (tenant == null || tenant.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return tenant;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> invalid(IllegalArgumentException e) {
        return Map.of("error", e.getMessage() == null ? "Invalid observation" : e.getMessage());
    }
}
