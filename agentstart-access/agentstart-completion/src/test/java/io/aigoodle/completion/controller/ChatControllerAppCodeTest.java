package io.aigoodle.completion.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.service.AppGenerateService;
import io.aigoodle.completion.service.ConversationHistoryService;
import io.aigoodle.completion.support.AppAccessResolver;
import io.aigoodle.completion.support.ChatAccessContext;
import io.aigoodle.completion.support.ChatAccessMode;
import io.aigoodle.completion.support.ChatAccessPolicy;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;

class ChatControllerAppCodeTest {

    private final AppGenerateService generations = mock(AppGenerateService.class);
    private final ConversationHistoryService history = mock(ConversationHistoryService.class);
    private final ChatAccessPolicy accessPolicy = mock(ChatAccessPolicy.class);
    private final ChatController controller = controller(history);

    @Test
    void listsConversationsUsingResolvedApplicationAndExecutionTenant() {
        authorizeAgent();
        when(history.conversations("tenant-current", "shared-app", 500))
                .thenReturn(List.of(Map.of("conversationId", "conversation-1", "name", "Agent task")));

        client().post()
                .uri("/agent-start/internal/apps/by-code/agent/conversations")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("appId", "untrusted-app", "limit", 10000))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok")
                .jsonPath("$.data[0].conversationId")
                .isEqualTo("conversation-1");

        verify(history).conversations("tenant-current", "shared-app", 500);
        verify(accessPolicy).authorizeInternalByCode("agent");
        verify(accessPolicy, never()).authorizeInternal(any());
    }

    @Test
    void loadsMessagesUsingPathConversationAndIgnoresBodyRoutingFields() {
        authorizeAgent();
        when(history.messages("tenant-current", "shared-app", "conversation-1", 25))
                .thenReturn(List.of(Map.of("role", "ASSISTANT", "content", "Generated image")));

        client().post()
                .uri("/agent-start/internal/apps/by-code/agent/conversations/conversation-1/messages")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("appId", "untrusted-app", "conversationId", "untrusted-conversation", "limit", 25))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data[0].content")
                .isEqualTo("Generated image");

        verify(history).messages("tenant-current", "shared-app", "conversation-1", 25);
    }

    @Test
    void deletesConversationUsingAuthorizedCodeAndExecutionTenant() {
        authorizeAgent();

        client().delete()
                .uri("/agent-start/internal/apps/by-code/agent/conversations/conversation-1")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ok");

        verify(history).delete("tenant-current", "shared-app", "conversation-1");
    }

    @Test
    void preservesStreamSessionAndInputsWhileRemovingClientRoutingOverrides() {
        authorizeAgent();
        OpenAIChatRequest request = new OpenAIChatRequest();
        request.setStream(true);
        request.setAppId("untrusted-app");
        request.setWorkflowId("untrusted-workflow");
        request.setDebug(true);
        request.setConversationId("conversation-1");
        request.setData(Map.of("query", "Generate an image", "parameters", Map.of("deep_think", false)));
        var events = Flux.just(ServerSentEvent.builder((Object) Map.of("answer", "Image ready"))
                .event("message")
                .build());
        when(generations.generateStream("shared-app", "tenant-current", "user-current", request))
                .thenReturn(events);

        var response = controller.internalCompletionsByCode("agent", request);

        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_EVENT_STREAM);
        assertThat(response.getBody()).isSameAs(events);
        assertThat(request.getAppId()).isNull();
        assertThat(request.getWorkflowId()).isNull();
        assertThat(request.getDebug()).isNull();
        assertThat(request.getConversationId()).isEqualTo("conversation-1");
        assertThat(request.getData()).containsEntry("parameters", Map.of("deep_think", false));
        verify(generations).generateStream("shared-app", "tenant-current", "user-current", request);
        verifyNoInteractions(history);
    }

    @ParameterizedTest
    @ValueSource(strings = {"list", "messages", "delete", "stream"})
    void rejectedCodeCannotReadMutateOrExecute(String operation) {
        when(accessPolicy.authorizeInternalByCode("forbidden"))
                .thenThrow(new PlatformException("app_not_found", "Application is not accessible", null));

        assertThatThrownBy(() -> {
                    switch (operation) {
                        case "list" -> controller.conversationsByCode("forbidden", null);
                        case "messages" -> controller.conversationMessagesByCode("forbidden", "conversation-1", null);
                        case "delete" -> controller.deleteConversationByCode("forbidden", "conversation-1");
                        case "stream" -> controller.internalCompletionsByCode("forbidden", new OpenAIChatRequest());
                        default -> throw new AssertionError(operation);
                    }
                })
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("not accessible");

        verifyNoInteractions(history, generations);
    }

    @Test
    void rejectsConversationOutsideResolvedAppAndTenant() {
        authorizeAgent();
        AppConversationService conversations = mock(AppConversationService.class);
        when(conversations.require("tenant-current", "shared-app", "foreign-conversation"))
                .thenThrow(new PlatformException("conversation_not_found", "Conversation not found", null));
        var scopedHistory = new ConversationHistoryService(providerOf(conversations), emptyProvider());

        assertThatThrownBy(() ->
                        controller(scopedHistory).conversationMessagesByCode("agent", "foreign-conversation", null))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("Conversation not found");

        verify(conversations).require("tenant-current", "shared-app", "foreign-conversation");
    }

    private void authorizeAgent() {
        when(accessPolicy.authorizeInternalByCode("agent"))
                .thenReturn(
                        new ChatAccessContext("shared-app", "tenant-current", "user-current", ChatAccessMode.INTERNAL));
    }

    private ChatController controller(ConversationHistoryService historyService) {
        return new ChatController(generations, new AppAccessResolver(emptyProvider()), accessPolicy, historyService);
    }

    private WebTestClient client() {
        return WebTestClient.bindToController(controller).build();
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
