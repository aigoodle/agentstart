package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.aigoodle.agent.entity.AppConversationEntity;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.memory.MemoryItem;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.memory.MemoryRole;
import io.aigoodle.memory.MemoryTier;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class ConversationHistoryServiceTest {

    @Test
    void returnsMessageDataAsAnObjectWithTypedParameters() {
        AppConversationService conversations = mock(AppConversationService.class);
        MemoryManager memory = mock(MemoryManager.class);
        AppConversationEntity conversation = new AppConversationEntity();
        conversation.setId("conversation-1"); conversation.setAppId("app-1"); conversation.setTenantId("default");
        when(conversations.require("default", "app-1", "conversation-1")).thenReturn(conversation);
        String json = io.aigoodle.common.util.JsonUtils.toJson(Map.of("version", 1, "businessId", "agent",
                "parameters", Map.of("deep_think", true, "count", 2), "skills", List.of(Map.of("id", "mes:quality", "label", "质量分析"))));
        when(memory.recall(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(new MemoryItem(
                "1", "default", "owner", "conversation-1", MemoryTier.CONVERSATION, MemoryRole.USER,
                "original question", .5, Instant.now(), null, 0, Map.of("data", json))));
        var history = new ConversationHistoryService(providerOf(conversations), providerOf(memory));
        var result = history.messages("default", "app-1", "conversation-1", 10).getFirst();
        assertThat(result).containsEntry("content", "original question");
        assertThat(result.get("data")).isInstanceOf(Map.class);
        var parameters = (Map<?, ?>) ((Map<?, ?>) result.get("data")).get("parameters");
        assertThat(parameters.get("count")).isEqualTo(2);
        assertThat(parameters.get("deep_think")).isEqualTo(true);
    }

    @Test
    void exposesSubmissionSnapshotAlongsideUnmodifiedUserText() {
        AppConversationService conversations = mock(AppConversationService.class);
        MemoryManager memory = mock(MemoryManager.class);
        AppConversationEntity conversation = new AppConversationEntity();
        conversation.setId("conversation-1"); conversation.setAppId("app-1"); conversation.setTenantId("default");
        when(conversations.require("default", "app-1", "conversation-1")).thenReturn(conversation);
        String snapshot = "{\"version\":1,\"tags\":[],\"images\":[]}";
        when(memory.recall(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(new MemoryItem(
                "1", "default", "owner", "conversation-1", MemoryTier.CONVERSATION, MemoryRole.USER,
                "original question", .5, Instant.now(), null, 0, Map.of("submission", snapshot))));
        var history = new ConversationHistoryService(providerOf(conversations), providerOf(memory));
        assertThat(history.messages("default", "app-1", "conversation-1", 10)).singleElement().satisfies(view ->
                assertThat(view).containsEntry("content", "original question").containsEntry("submission", snapshot));
    }

    @Test
    void buildsAReadableConversationSummaryFromTheFirstUserMessage() {
        AppConversationService conversations = mock(AppConversationService.class);
        MemoryManager memory = mock(MemoryManager.class);
        AppConversationEntity conversation = new AppConversationEntity();
        conversation.setId("conversation-1");
        conversation.setName("New conversation");
        conversation.setAppId("app-1");
        conversation.setTenantId("default");
        conversation.setFromEndUserId("user-1");
        when(conversations.listByApp("default", "app-1")).thenReturn(List.of(conversation));
        when(memory.recall(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(
                item("1", MemoryRole.ASSISTANT, "Hello"),
                item("2", MemoryRole.USER, "Explain the quarterly report")));
        ConversationHistoryService history =
                new ConversationHistoryService(providerOf(conversations), providerOf(memory));

        List<Map<String, Object>> views = history.conversations("default", "app-1", 10);

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view).containsEntry("conversationId", "conversation-1");
            assertThat(view).containsEntry("userId", "user-1");
            assertThat(view).containsEntry("firstMessage", "Explain the quarterly report");
        });
    }

    @Test
    void readsAppTranscriptWithoutUsingTheOperatorsPersonalIdentity() {
        AppConversationService conversations = mock(AppConversationService.class);
        MemoryManager memory = mock(MemoryManager.class);
        AppConversationEntity conversation = new AppConversationEntity();
        conversation.setId("conversation-1"); conversation.setAppId("app-1"); conversation.setTenantId("tenant-1");
        when(conversations.require("tenant-1", "app-1", "conversation-1")).thenReturn(conversation);
        when(memory.recall(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(item("1", MemoryRole.USER, "question")));
        var history = new ConversationHistoryService(providerOf(conversations), providerOf(memory));
        assertThat(history.messages("tenant-1", "app-1", "conversation-1", 500)).hasSize(1);
        org.mockito.Mockito.verify(memory).recall(new io.aigoodle.memory.MemoryQuery("tenant-1", null,
                "conversation-1", null, java.util.Set.of(MemoryTier.CONVERSATION), 500, null, "app-1"));
        org.mockito.Mockito.verify(memory, org.mockito.Mockito.never()).history(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt());
    }

    private static MemoryItem item(String id, MemoryRole role, String content) {
        return new MemoryItem(
                id,
                "default",
                "app-1",
                "conversation-1",
                MemoryTier.SHORT_TERM,
                role,
                content,
                .5,
                Instant.now(),
                null,
                0,
                Map.of());
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }
}
