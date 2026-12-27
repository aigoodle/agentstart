package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.entity.AppConversationEntity;
import io.aigoodle.agent.mapper.AppConversationMapper;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.artifact.ChatArtifactService;
import io.aigoodle.common.exception.PlatformException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class ConversationHistoryDeleteTest {

    @Test
    void bothDeletionRoutesRemoveOnlyTheDeletedRowsArtifactBindings() {
        var mapper = mock(AppConversationMapper.class);
        var row = new AppConversationEntity();
        row.setTenantId("default");
        row.setAppId("app");
        row.setId("chat");
        when(mapper.selectOne(any())).thenReturn(row);
        when(mapper.delete(any())).thenReturn(1, 1, 0);
        var files = mock(ChatArtifactService.class);
        var memory = mock(io.aigoodle.memory.MemoryManager.class);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ChatArtifactService.class, () -> files);
            context.registerBean(AppConversationService.class, () -> new AppConversationService(mapper, memory));
            context.register(ConversationArtifactCleanup.class);
            context.refresh();
            var conversations = context.getBean(AppConversationService.class);
            conversations.delete("chat");
            conversations.delete("default", "app", "chat");
            conversations.delete("chat"); // A concurrent deletion has already removed this row.
        }
        verify(files, times(2)).forgetConversation("default", "app", "chat");
        verify(memory, times(2)).forgetConversation(eq("default"), anyString(), eq("chat"));
    }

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
