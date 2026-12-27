package io.aigoodle.completion.service;

import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.artifact.ChatArtifactService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** The completion module owns the association between conversations and stored chat files. */
@Component
@ConditionalOnClass(AppConversationService.class)
final class ConversationArtifactCleanup {
    private final ObjectProvider<ChatArtifactService> files;

    ConversationArtifactCleanup(ObjectProvider<ChatArtifactService> files) {
        this.files = files;
    }

    @EventListener
    void removeReferences(AppConversationService.Deleted deleted) {
        files.ifAvailable(service -> service.forgetConversation(
                deleted.tenantId(), deleted.appId(), deleted.conversationId()));
    }
}
