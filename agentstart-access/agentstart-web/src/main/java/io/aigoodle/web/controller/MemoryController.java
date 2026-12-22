package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.memory.MemoryInspector;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Keep personal search terms out of URLs, server access logs and browser caches. */
@RestController
@ConditionalOnBean(MemoryInspector.class)
@RequestMapping("/memories")
public class MemoryController {
    public record OwnerQuery(String keyword, int page, int pageSize) {}

    private final MemoryInspector inspector;

    public MemoryController(MemoryInspector inspector) {
        this.inspector = inspector;
    }

    @PostMapping("/owners")
    public ResponseEntity<ApiResponse<MemoryInspector.Owners>> owners(@RequestBody OwnerQuery query) {
        requireAdmin();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(inspector.owners(query.keyword(), query.page(), query.pageSize())));
    }

    @PostMapping("/search")
    public ResponseEntity<ApiResponse<MemoryInspector.Result>> search(@RequestBody MemoryInspector.Query query) {
        requireAdmin();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(inspector.search(query)));
    }

    private static void requireAdmin() {
        var user = UserContextHolder.get();
        if (user == null
                || user.getUserId() == null
                || user.getUserId().isBlank()
                || (user.getPrincipalType() != null && user.getPrincipalType() != PrincipalType.USER)
                || user.getRoles() == null
                || user.getRoles().stream()
                        .noneMatch(role -> "TENANT_ADMIN".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅租户管理员可查看用户记忆");
        }
    }
}
