package io.aigoodle.web.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.channel.ChannelConversationService;
import io.aigoodle.channel.ChannelEventLogService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ChannelMessageQueueTest {
    @AfterEach
    void clearContext() {
        UserContextHolder.clear();
    }

    @Test
    void returnsEveryMessageEvenWhenContactsRepeatOrAnAggregateDoesNotExist() {
        var conversations = mock(ChannelConversationService.class);
        var events = mock(ChannelEventLogService.class);
        var first = mock(ChannelEventLogService.View.class);
        var second = mock(ChannelEventLogService.View.class);
        var legacy = mock(ChannelEventLogService.View.class);
        for (var event : List.of(first, second, legacy)) {
            when(event.connectionId()).thenReturn("mailbox");
            when(event.conversationId()).thenReturn(event == legacy ? "legacy" : "alice");
        }
        when(events.numberedPage("tenant-a", "native", "email", "mailbox", null, "INBOUND", null, 2, 10))
                .thenReturn(new ChannelEventLogService.NumberedPage(List.of(first, second, legacy), List.of(first), 23, 2, 10));
        when(conversations.findByScopes(eq("tenant-a"), anyList())).thenReturn(List.of());
        UserContextHolder.set(CurrentUser.builder().tenantId("tenant-a").build());
        var controller = new ChannelConversationController(conversations, events, null);

        var result = controller.messagePage("native", "email", "mailbox", "INBOUND", null, 2, 10).getData();

        assertThat(result.items()).containsExactly(first, second, legacy);
        assertThat(result.references()).containsExactly(first);
        assertThat(result.total()).isEqualTo(23);
        assertThat(result.page()).isEqualTo(2);
        assertThat(result.conversations()).isEmpty();
        verify(conversations).findByScopes("tenant-a", List.of(
                new ChannelConversationService.Scope("mailbox", "alice"),
                new ChannelConversationService.Scope("mailbox", "alice"),
                new ChannelConversationService.Scope("mailbox", "legacy")));
        verify(conversations, never()).numberedPage(any(), any(), any(), any(), anyInt(), anyInt());
    }
}
