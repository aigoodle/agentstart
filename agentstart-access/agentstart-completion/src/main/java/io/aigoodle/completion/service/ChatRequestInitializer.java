package io.aigoodle.completion.service;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import java.util.Objects;
import org.slf4j.Logger;
import org.springframework.beans.factory.ObjectProvider;

/** Ensures chat requests have a conversation identity and best-effort catalog record. */
final class ChatRequestInitializer {

    private final ObjectProvider<AppConversationService> conversationServiceProvider;
    private final Logger logger;

    ChatRequestInitializer(ObjectProvider<AppConversationService> conversationServiceProvider, Logger logger) {
        this.conversationServiceProvider = conversationServiceProvider;
        this.logger = logger;
    }

    void initialize(AppEntity application, OpenAIChatRequest request) {
        ensureConversationId(request);
        createConversationRecord(application, request);
    }

    private static void ensureConversationId(OpenAIChatRequest request) {
        if (request.getConversationId() == null || request.getConversationId().isBlank()) {
            request.setConversationId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr());
        }
    }

    private void createConversationRecord(AppEntity application, OpenAIChatRequest request) {
        AppConversationService conversationService = conversationServiceProvider.getIfAvailable();
        if (conversationService == null) {
            return;
        }
        boolean api = UserContextHolder.currentPrincipalType() == PrincipalType.APP_API_KEY;
        try {
            String owner = UserContextHolder.currentUserId();
            var row = api
                    ? conversationService.ensure(
                            request.getConversationId(),
                            application.getId(),
                            application.getTenantId(),
                            request.lastUserMessage(),
                            "api",
                            owner)
                    : conversationService.ensure(
                            request.getConversationId(),
                            application.getId(),
                            application.getTenantId(),
                            request.lastUserMessage());
            if (row == null) {
                if (api) throw new PlatformException("conversation_unavailable", "Conversation unavailable", null);
                return;
            }
            boolean apiSession = "api".equals(row.getFromSource());
            // Legacy API calls used "web" without an account. Never adopt a console user's transcript.
            boolean legacyApi = api
                    && "web".equals(row.getFromSource())
                    && row.getFromAccountId() == null
                    && row.getFromEndUserId() == null
                    && owner == null;
            if ((api != apiSession && !legacyApi)
                    || (apiSession && !Objects.equals(owner, row.getFromEndUserId()))
                    || (apiSession
                            && row.getFromAccountId() != null
                            && !Objects.equals(owner, row.getFromAccountId()))) {
                throw new PlatformException("conversation_id_conflict", "Conversation source or owner differs", null);
            }
        } catch (PlatformException exception) {
            // A conversation ownership failure must stop the run before memory is accessed.
            throw exception;
        } catch (Exception exception) {
            if (api)
                throw new PlatformException("conversation_unavailable", "Unable to verify the conversation", exception);
            logger.debug("Conversation upsert skipped: {}", exception.getMessage());
        }
    }
}
