package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;
import static io.aigoodle.common.context.UserContextHolder.currentUserId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.DigitalHumanMaterialLibrary;
import io.aigoodle.artifact.DigitalHumanMaterialLibrary.Material;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/digital-human/materials")
@ConditionalOnBean(DigitalHumanMaterialLibrary.class)
public class DigitalHumanMaterialController {
    private final DigitalHumanMaterialLibrary library;

    public DigitalHumanMaterialController(DigitalHumanMaterialLibrary library) {
        this.library = library;
    }

    @GetMapping
    public ApiResponse<List<Material>> list(
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "") String q) {
        return ApiResponse.ok(library.list(currentTenantId(), currentUserId(), limit, offset, q));
    }

    public record Save(String name) {}

    @PutMapping("/{artifactId}")
    public ApiResponse<Material> save(@PathVariable String artifactId, @RequestBody Save request) {
        return ApiResponse.ok(library.save(currentTenantId(), currentUserId(), artifactId, request.name()));
    }

    @DeleteMapping("/{artifactId}")
    public ApiResponse<Void> remove(@PathVariable String artifactId) {
        library.remove(currentTenantId(), currentUserId(), artifactId);
        return ApiResponse.ok();
    }
}
