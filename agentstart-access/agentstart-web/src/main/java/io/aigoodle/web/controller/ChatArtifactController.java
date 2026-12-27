package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.*;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.ChatArtifactService;
import io.aigoodle.artifact.ChatArtifactService.Ref;
import io.aigoodle.artifact.ChatArtifactService.Scope;
import io.aigoodle.common.context.PrincipalType;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Resolves an opaque, owner-bound reference. Content remains behind the existing artifact download endpoint. */
@RestController
@RequestMapping("/artifacts/chat")
@ConditionalOnBean(ChatArtifactService.class)
public class ChatArtifactController {
    private final ChatArtifactService service;

    public ChatArtifactController(ChatArtifactService service) {
        this.service = service;
    }

    @GetMapping("/{refId}")
    public ApiResponse<Ref> get(@PathVariable String refId) {
        return ApiResponse.ok(service.resolve(scope(refId), refId));
    }

    @GetMapping("/{refId}/versions")
    public ApiResponse<List<Ref>> versions(@PathVariable String refId) {
        return ApiResponse.ok(service.versions(scope(refId), refId));
    }

    private Scope scope(String refId) {
        String user = currentUserId();
        PrincipalType principal = currentPrincipalType();
        if (user == null || user.isBlank() || principal == PrincipalType.ANONYMOUS)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        if (principal == PrincipalType.APP_API_KEY)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请使用个人账户访问聊天文件");
        try {
            Scope scope = service.ownerScope(currentTenantId(), user, refId);
            if (principal == PrincipalType.CHAT_SESSION && !scope.appId().equals(currentAppId()))
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "聊天文件不存在或无权限。");
            return scope;
        } catch (IllegalArgumentException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "聊天文件不存在或无权限。");
        }
    }
}
