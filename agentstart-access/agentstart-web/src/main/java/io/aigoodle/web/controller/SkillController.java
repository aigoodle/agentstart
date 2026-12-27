package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.skill.entity.SkillEntity;
import io.aigoodle.skill.service.SaveSkillRequest;
import io.aigoodle.skill.service.SkillSandbox;
import io.aigoodle.skill.service.SkillService;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@RestController
@ConditionalOnBean(SkillService.class)
@RequestMapping("/skills")
public class SkillController {
    private final SkillService service;

    public SkillController(SkillService service) {
        this.service = service;
    }

    @GetMapping
    public Mono<ApiResponse<List<SkillEntity>>> list(@RequestParam(required = false) String status) {
        return blocking(() -> ApiResponse.ok(service.list(currentTenantId(), status)));
    }

    @GetMapping("/{id}")
    public Mono<ApiResponse<SkillEntity>> get(@PathVariable String id) {
        return blocking(() -> ApiResponse.ok(service.require(currentTenantId(), id)));
    }

    @PostMapping
    public Mono<ApiResponse<SkillEntity>> create(@RequestBody SaveSkillRequest request) {
        return blocking(() -> ApiResponse.ok(service.create(currentTenantId(), request)));
    }

    @PutMapping("/{id}")
    public Mono<ApiResponse<SkillEntity>> update(@PathVariable String id, @RequestBody SaveSkillRequest request) {
        return blocking(() -> ApiResponse.ok(service.update(currentTenantId(), id, request)));
    }

    public record Status(String status, Long version) {}

    public record Execution(long version, String stdin) {}

    @PostMapping("/{id}/status")
    public Mono<ApiResponse<SkillEntity>> status(@PathVariable String id, @RequestBody Status body) {
        return blocking(() -> ApiResponse.ok(service.setStatus(currentTenantId(), id, body.status(), body.version())));
    }

    @GetMapping("/{id}/package")
    public Mono<ApiResponse<SkillService.Review>> review(@PathVariable String id) {
        return blocking(() -> ApiResponse.ok(service.review(currentTenantId(), id)));
    }

    @PostMapping("/{id}/execute")
    public Mono<ApiResponse<SkillSandbox.Result>> execute(@PathVariable String id, @RequestBody Execution request) {
        return blocking(
                () -> ApiResponse.ok(service.execute(currentTenantId(), id, request.version(), request.stdin())));
    }

    /** JDBC、解压和远程执行不能占用 WebFlux 事件线程。 */
    static <T> Mono<T> blocking(Supplier<T> action) {
        var caller = UserContextHolder.get();
        return Mono.deferContextual(context -> {
            var principal = UserContextHolder.getReactive(context).orElse(caller);
            return Mono.fromCallable(() -> UserContextHolder.callAs(principal, action))
                    .subscribeOn(Schedulers.boundedElastic());
        });
    }

    @DeleteMapping("/{id}")
    public Mono<ApiResponse<Void>> delete(@PathVariable String id) {
        return blocking(() -> {
            service.delete(currentTenantId(), id);
            return ApiResponse.ok();
        });
    }
}
