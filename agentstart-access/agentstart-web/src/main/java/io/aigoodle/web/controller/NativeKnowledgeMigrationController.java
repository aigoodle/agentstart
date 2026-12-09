package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.knowledge.index.NativeIndexMigrationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnBean(NativeIndexMigrationService.class)
@RequestMapping("/datasets/{datasetId}/rag")
public class NativeKnowledgeMigrationController {
    private final NativeIndexMigrationService migration;

    public NativeKnowledgeMigrationController(NativeIndexMigrationService migration) {
        this.migration = migration;
    }

    @PostMapping("/migrate-native")
    public ApiResponse<NativeIndexMigrationService.Result> migrate(@PathVariable String datasetId) {
        return ApiResponse.ok(migration.migrate(UserContextHolder.currentTenantId(), datasetId));
    }
}
