package io.aigoodle.telemetry.server;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.store.JdbcObservationStore;
import java.util.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@EnableConfigurationProperties(CollectorProperties.class)
public class CollectorController {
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
