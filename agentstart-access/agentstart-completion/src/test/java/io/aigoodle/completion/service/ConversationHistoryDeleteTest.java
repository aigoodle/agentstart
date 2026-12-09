package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.common.exception.PlatformException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class ConversationHistoryDeleteTest {

    @Test
    void delegatesDeletionWithExplicitTenantAndApplicationScope() {
        AppConversationService conversations = mock(AppConversationService.class);
        var history = new ConversationHistoryService(providerOf(conversations), emptyProvider());

        history.delete("tenant-current", "shared-app", "conversation-1");

        verify(conversations).delete("tenant-current", "shared-app", "conversation-1");
        verifyNoMoreInteractions(conversations);
    }

    @Test
    void retainsScopedServiceRejectionForForeignConversation() {
        AppConversationService conversations = mock(AppConversationService.class);
        doThrow(new PlatformException("conversation_not_found", "Conversation not found", null))
                .when(conversations)
                .delete("tenant-current", "shared-app", "foreign-conversation");
        var history = new ConversationHistoryService(providerOf(conversations), emptyProvider());

        assertThatThrownBy(() -> history.delete("tenant-current", "shared-app", "foreign-conversation"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("Conversation not found");
        verify(conversations).delete("tenant-current", "shared-app", "foreign-conversation");
    }

    @Test
    void doesNotReportSuccessfulDeletionWhenConversationServiceIsUnavailable() {
        var history = new ConversationHistoryService(emptyProvider(), emptyProvider());

        assertThatThrownBy(() -> history.delete("tenant-current", "shared-app", "conversation-1"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("not enabled");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        return mock(ObjectProvider.class);
    }
}
