package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.directory.DepartmentInfo;
import io.aigoodle.organization.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** The authenticated subject is resolved here, never from a path or a request DTO. */
@RestController
@RequestMapping("/organization")
@ConditionalOnBean(OrganizationWork.class)
public class OrganizationController {
    private final OrganizationDirectory directory;
    private final OrganizationWork work;
    private final OrganizationMessages im;
    private final OrganizationAgentService agents;
    private final OrganizationStore store;

    public OrganizationController(
            OrganizationDirectory directory,
            OrganizationWork work,
            OrganizationMessages im,
            OrganizationAgentService agents,
            OrganizationStore store) {
        this.directory = directory;
        this.work = work;
        this.im = im;
        this.agents = agents;
        this.store = store;
    }

    @GetMapping("/me")
    public ApiResponse<Map<String, Object>> me() {
        var u = directory.caller();
        return ApiResponse.ok(directory.view(directory.require(u.getTenantId(), u.getUserId())));
    }

    @GetMapping("/members")
    public ApiResponse<Map<String, Object>> members(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String departmentId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "100") int size) {
        var u = directory.caller();
        var result = directory.search(u.getTenantId(), keyword, departmentId, page, size);
        var publicUsers = agents.publicChatUsers(u.getTenantId());
        @SuppressWarnings("unchecked")
        var users = (List<Map<String, Object>>) result.get("items");
        users.forEach(m -> m.put("publicChat", publicUsers.contains(m.get("id"))));
        return ApiResponse.ok(result);
    }

    @GetMapping("/departments")
    public ApiResponse<List<DepartmentInfo>> departments(@RequestParam(required = false) String parentId) {
        return ApiResponse.ok(directory.departments(
                directory.caller().getTenantId(), parentId == null || parentId.isBlank() ? null : parentId));
    }

    @GetMapping("/me/agent")
    public ApiResponse<Map<String, Object>> agent() {
        var u = directory.caller();
        return ApiResponse.ok(agents.me(u.getTenantId(), u.getUserId()));
    }

    @PatchMapping("/me/agent")
    public ApiResponse<Map<String, Object>> update(@RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(store.updatePolicy(u.getTenantId(), u.getUserId(), body, agents));
    }

    @PostMapping("/me/agent/suggestions")
    public ApiResponse<Map<String, Object>> suggestions() {
        var u = directory.caller();
        return ApiResponse.ok(agents.suggestions(u.getTenantId(), u.getUserId()));
    }

    @PostMapping("/assignments/preview")
    public ApiResponse<Map<String, Object>> preview(@RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(agents.preview(u.getTenantId(), u.getUserId(), body));
    }

    @GetMapping("/summary")
    public ApiResponse<Map<String, Object>> summary() {
        var u = directory.caller();
        return ApiResponse.ok(store.summary(u.getTenantId(), u.getUserId()));
    }

    @GetMapping("/conversations")
    public ApiResponse<List<Map<String, Object>>> conversations() {
        var u = directory.caller();
        return ApiResponse.ok(im.list(u.getTenantId(), u.getUserId()));
    }

    @PostMapping("/conversations")
    public ApiResponse<Map<String, Object>> createConversation(@RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(im.create(u.getTenantId(), u.getUserId(), body));
    }

    @PutMapping("/conversations/{id}/members")
    public ApiResponse<Map<String, Object>> replace(@PathVariable String id, @RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(im.replace(u.getTenantId(), u.getUserId(), id, body));
    }

    @PostMapping("/conversations/{id}/leave")
    public ApiResponse<Boolean> leave(@PathVariable String id) {
        var u = directory.caller();
        im.leave(u.getTenantId(), u.getUserId(), id);
        return ApiResponse.ok(true);
    }

    @GetMapping("/conversations/{id}/messages")
    public ApiResponse<List<Map<String, Object>>> history(
            @PathVariable String id,
            @RequestParam(required = false) Long before,
            @RequestParam(required = false) Long after,
            @RequestParam(defaultValue = "50") int limit) {
        var u = directory.caller();
        return ApiResponse.ok(im.history(u.getTenantId(), u.getUserId(), id, before, after, limit));
    }

    @PostMapping("/conversations/{id}/messages")
    public ApiResponse<Map<String, Object>> send(@PathVariable String id, @RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(im.send(u.getTenantId(), u.getUserId(), id, body));
    }

    public record Read(long seq) {}

    @PutMapping("/conversations/{id}/read")
    public ApiResponse<Boolean> read(@PathVariable String id, @RequestBody Read request) {
        var u = directory.caller();
        im.read(u.getTenantId(), u.getUserId(), id, request.seq());
        return ApiResponse.ok(true);
    }

    @GetMapping("/work-items")
    public ApiResponse<List<Map<String, Object>>> tasks(@RequestParam(defaultValue = "all") String view) {
        var u = directory.caller();
        return ApiResponse.ok(work.list(u.getTenantId(), u.getUserId(), view));
    }

    @GetMapping("/work-items/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable String id) {
        var u = directory.caller();
        return ApiResponse.ok(work.detail(u.getTenantId(), u.getUserId(), id));
    }

    @PostMapping("/work-items")
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(work.create(u.getTenantId(), u.getUserId(), body));
    }

    @PutMapping("/work-items/{id}/draft")
    public ApiResponse<Map<String, Object>> draft(@PathVariable String id, @RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(work.draft(u.getTenantId(), u.getUserId(), id, body));
    }

    @PostMapping("/work-items/{id}/actions")
    public ApiResponse<Map<String, Object>> action(@PathVariable String id, @RequestBody Map<String, Object> body) {
        var u = directory.caller();
        return ApiResponse.ok(work.act(u.getTenantId(), u.getUserId(), id, body));
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Map<String, Object>>> events(@RequestParam(defaultValue = "0") long after) {
        CurrentUser mvcUser = UserContextHolder.get();
        return Flux.deferContextual(context -> {
            var caller = UserContextHolder.getReactive(context).orElse(mvcUser);
            var cursor = new AtomicLong(Math.max(0, after));
            return Flux.interval(Duration.ZERO, Duration.ofSeconds(1))
                    .onBackpressureDrop()
                    .concatMap(
                            tick -> Mono.fromCallable(() -> UserContextHolder.callAs(caller, () -> {
                                        var u = directory.caller();
                                        var batch = store.events(u.getTenantId(), u.getUserId(), cursor.get());
                                        if (batch.isEmpty() && tick % 15 == 0)
                                            return List.<Map<String, Object>>of(
                                                    Map.of("type", "HEARTBEAT", "cursor", cursor.get()));
                                        return batch;
                                    }))
                                    .subscribeOn(Schedulers.boundedElastic())
                                    .flatMapMany(Flux::fromIterable),
                            1)
                    .map(update -> {
                        long seq = ((Number) update.get("cursor")).longValue();
                        cursor.set(seq);
                        return ServerSentEvent.builder(update)
                                .id(Long.toString(seq))
                                .build();
                    })
                    .take(Duration.ofMinutes(10));
        });
    }
}
