package io.aigoodle.completion.service;

import io.aigoodle.artifact.ChatArtifactService;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Admission is intentionally restricted to authenticated first-party chat. */
@Component
final class ChatFiles {
    private final ObjectProvider<ChatArtifactService> stores;
    private final boolean enabled;
    private final int threshold;
    private final int budget;

    ChatFiles(ObjectProvider<ChatArtifactService> stores,
            @Value("${spring-agent.artifacts.chat.enabled:true}") boolean enabled,
            @Value("${spring-agent.artifacts.chat.inline-bytes:8192}") int threshold,
            @Value("${spring-agent.artifacts.chat.context-characters:24000}") int budget) {
        this.stores = stores;
        this.enabled = enabled;
        this.threshold = Math.clamp(threshold, 256, 1024 * 1024);
        this.budget = Math.clamp(budget, 256, 256 * 1024);
    }

    ChatFileTurn open(String appId, OpenAIChatRequest request) {
        String owner = UserContextHolder.currentUserId();
        if (!enabled || owner == null || owner.isBlank() || request.getConversationId() == null
                || UserContextHolder.currentPrincipalType() == PrincipalType.APP_API_KEY
                || UserContextHolder.currentPrincipalType() == PrincipalType.ANONYMOUS
                || request.getChatOverrides() != null || request.getResponseFormat() != null) return null;
        var service = stores.getIfAvailable();
        if (service == null) return null;
        var scope = new ChatArtifactService.Scope(
                UserContextHolder.currentTenantId(), owner, appId, request.getConversationId());
        var data = request.getData();
        var query = data != null && data.get("query") instanceof String q ? q : request.lastUserMessage();
        var context = new ChatFileContext(service, scope, query, data == null ? null : data.get("attachments"), budget);
        return new ChatFileTurn(service, scope, context, threshold);
    }
}
