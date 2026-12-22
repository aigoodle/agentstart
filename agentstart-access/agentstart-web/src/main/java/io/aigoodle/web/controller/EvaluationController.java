package io.aigoodle.web.controller;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.evaluation.EvaluationService;
import io.aigoodle.evaluation.EvaluationSets;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.web.bind.annotation.*;

/** JSON value types at the HTTP boundary work with both Jackson 2 and 3 hosts. */
@RestController
@ConditionalOnClass(name = "io.aigoodle.evaluation.EvaluationService")
@ConditionalOnBean(type = "io.aigoodle.evaluation.EvaluationService")
@RequestMapping("/eval")
public class EvaluationController {
    private final EvaluationSets sets;
    private final EvaluationService runs;

    public EvaluationController(EvaluationSets sets, EvaluationService runs) {
        this.sets = sets;
        this.runs = runs;
    }

    private static ObjectNode node(Map<String, Object> body) {
        return JsonUtils.mapper().valueToTree(body == null ? Map.of() : body);
    }

    private static ApiResponse<Object> ok(Object data) {
        return ApiResponse.ok(JsonUtils.convert(data, Object.class));
    }

    @GetMapping("/sets")
    public ApiResponse<Object> sets() {
        return ok(sets.list());
    }

    @PostMapping("/sets")
    public ApiResponse<Object> create(@RequestBody Map<String, Object> body) {
        return ok(sets.save(null, node(body)));
    }

    @GetMapping("/sets/{id}")
    public ApiResponse<Object> set(@PathVariable String id) {
        return ok(sets.get(id));
    }

    @PutMapping("/sets/{id}")
    public ApiResponse<Object> update(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ok(sets.save(id, node(body)));
    }

    @PostMapping("/sets/{id}/imports")
    public ApiResponse<Object> append(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ok(sets.append(id, node(body)));
    }

    @PostMapping("/sets/{id}/versions")
    public ApiResponse<Object> freeze(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ok(sets.freeze(id, node(body)));
    }

    @GetMapping("/versions/{id}")
    public ApiResponse<Object> version(@PathVariable String id) {
        return ok(sets.version(id));
    }

    @PostMapping("/targets/contract")
    public ApiResponse<Object> contract(@RequestBody Map<String, Object> body) {
        return ok(runs.contract(node(body)));
    }

    @PostMapping("/plans/validate")
    public ApiResponse<Object> validate(@RequestBody Map<String, Object> body) {
        return ok(runs.validate(node(body)));
    }

    @PostMapping("/runs")
    public ApiResponse<Object> run(@RequestBody Map<String, Object> body) {
        return ok(runs.run(node(body)));
    }

    @GetMapping("/runs")
    public ApiResponse<Object> runs() {
        return ok(runs.list());
    }

    @GetMapping("/runs/{id}")
    public ApiResponse<Object> run(@PathVariable String id) {
        return ok(runs.get(id));
    }

    @GetMapping("/runs/{id}/items")
    public ApiResponse<Object> items(@PathVariable String id) {
        return ok(runs.items(id));
    }

    @GetMapping("/runs/{id}/items/{itemId}")
    public ApiResponse<Object> item(@PathVariable String id, @PathVariable String itemId) {
        return ok(runs.item(id, itemId));
    }

    @PostMapping("/runs/{id}/cancel")
    public ApiResponse<Object> cancel(@PathVariable String id) {
        return ok(runs.cancel(id));
    }

    @PostMapping("/runs/{id}/retry-errors")
    public ApiResponse<Object> retry(@PathVariable String id, @RequestBody(required = false) Map<String, Object> body) {
        return ok(runs.derive(id, true, node(body)));
    }

    @PostMapping("/runs/{id}/rescore")
    public ApiResponse<Object> rescore(
            @PathVariable String id, @RequestBody(required = false) Map<String, Object> body) {
        return ok(runs.derive(id, false, node(body)));
    }

    @PostMapping("/runs/{id}/accept-baseline")
    public ApiResponse<Object> accept(@PathVariable String id) {
        return ok(runs.accept(id));
    }

    @GetMapping("/runs/{id}/compare")
    public ApiResponse<Object> compare(@PathVariable String id, @RequestParam String baselineId) {
        return ok(runs.compare(id, baselineId));
    }

    @PostMapping("/items/{id}/reviews")
    public ApiResponse<Object> review(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ok(runs.review(id, node(body)));
    }
}
