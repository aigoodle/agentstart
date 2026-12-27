package io.aigoodle.completion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.aigoodle.agent.api.AgentClient;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.entity.AppApiTokenEntity;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppApiTokenService;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.completion.support.ChatAccessContext;
import io.aigoodle.completion.support.ChatAccessMode;
import io.aigoodle.completion.support.ChatAccessPolicy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.test.StepVerifier;

/** Exercise actual Servlet async dispatch and Netty flushing with the same chat implementation. */
class ChatStreamingHttpTest {
    private static final String CHAT = "/v1/chat/completions";
    private static final String STREAM =
            """
            {"messages":[{"role":"user","content":"hello"}],"stream":true}
            """;
    private static final ParameterizedTypeReference<ServerSentEvent<String>> SSE =
            new ParameterizedTypeReference<>() {};

    @ParameterizedTest
    @EnumSource(
            value = WebApplicationType.class,
            names = {"REACTIVE", "SERVLET"})
    void streamsBeforeGenerationCompletesAndKeepsJsonResponses(WebApplicationType stack) {
        try (var context = new SpringApplicationBuilder(
                        StandaloneCompletionHttpTest.TestApplication.class, ChatFixture.class)
                .web(stack)
                .run("--server.port=0", "--server.address=127.0.0.1")) {
            var runtime = context.getBean(ChatFixture.class);
            var client = WebTestClient.bindToServer()
                    .baseUrl("http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port")
                            + "/agent-start")
                    .build();
            assertOpenAiStream(client, runtime);
            assertInternalStream(client, runtime, stack);
            assertDifyResponses(client);
            assertUnauthorized(client);
        }
    }

    private static void assertOpenAiStream(WebTestClient client, ChatFixture runtime) {
        try {
            var chunks = post(client, CHAT, STREAM)
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)
                    .returnResult(SSE)
                    .getResponseBody();
            StepVerifier.create(chunks)
                    .assertNext(first -> {
                        assertThat(first.id()).isNull();
                        assertThat(first.event()).isNull();
                        assertThat(first.data()).contains("chat.completion.chunk", "assistant");
                    })
                    .assertNext(token -> assertThat(token.data()).contains("first"))
                    .then(runtime.finish::countDown)
                    .assertNext(token -> assertThat(token.data()).contains("second"))
                    .assertNext(last -> assertThat(last.data()).contains("\"stop\""))
                    .assertNext(done -> assertThat(done.data()).isEqualTo("[DONE]"))
                    .expectComplete()
                    .verify(Duration.ofSeconds(5));
        } finally {
            runtime.finish.countDown();
        }
    }

    private static void assertInternalStream(WebTestClient client, ChatFixture runtime, WebApplicationType stack) {
        post(client, "/internal/apps/app/chat/completions", STREAM)
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)
                .expectBody(String.class)
                .value(body -> assertThat(body).contains("id:1", "event:chat_started", "event:message_end"));
        if (stack == WebApplicationType.REACTIVE) {
            assertThat(runtime.authorizationThread).startsWith("agentstart-http-");
        } else {
            assertThat(runtime.authorizationThread).doesNotStartWith("agentstart-http-");
        }
    }

    private static void assertDifyResponses(WebTestClient client) {
        post(client, "/chat-messages", Map.of("query", "hello", "response_mode", "streaming"))
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)
                .expectBody(String.class)
                .value(body -> assertThat(body)
                        .contains("event:message", "\"answer\":\"first\"", "\"event\":\"message_end\""));
        post(client, "/chat-messages", Map.of("query", "hello", "response_mode", "blocking"))
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.answer")
                .isEqualTo("firstsecond");
    }

    private static void assertUnauthorized(WebTestClient client) {
        client.post()
                .uri(CHAT)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(STREAM)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("invalid_api_key");
    }

    private static WebTestClient.ResponseSpec post(WebTestClient client, String path, Object body) {
        return client.post()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer fixture")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    @Configuration(proxyBeanMethods = false)
    static class ChatFixture {
        final CountDownLatch finish = new CountDownLatch(1);
        volatile String authorizationThread;

        @Bean
        AppApiTokenService tokens() {
            var tokens = mock(AppApiTokenService.class);
            var token = new AppApiTokenEntity();
            token.setTenantId("tenant");
            token.setAppId("app");
            when(tokens.findByToken("fixture")).thenReturn(token);
            return tokens;
        }

        @Bean
        AppService apps() {
            var apps = mock(AppService.class);
            var app = new AppEntity();
            app.setId("app");
            app.setTenantId("tenant");
            app.setMode("agent");
            app.setEnableApi(true);
            app.setPublished(true);
            when(apps.requireForChat("tenant", "app")).thenReturn(app);
            return apps;
        }

        @Bean
        ChatAccessPolicy accessPolicy() {
            var policy = mock(ChatAccessPolicy.class);
            when(policy.authorizeExternal("app"))
                    .thenReturn(new ChatAccessContext("app", "tenant", null, ChatAccessMode.EXTERNAL_API));
            when(policy.authorizeInternal("app")).thenAnswer(call -> {
                authorizationThread = Thread.currentThread().getName();
                return new ChatAccessContext("app", "tenant", "user", ChatAccessMode.INTERNAL);
            });
            return policy;
        }

        @Bean
        AgentClient agents() {
            var agents = mock(AgentClient.class);
            var prepared = mock(AgentClient.PreparedAgent.class);
            when(agents.prepare(eq("tenant"), eq("app"), isNull(), eq(false), any()))
                    .thenReturn(prepared);
            when(prepared.run(any(), any())).thenAnswer(call -> {
                assertThat(UserContextHolder.currentTenantId()).isEqualTo("tenant");
                Consumer<String> tokens = call.getArgument(1);
                if (tokens != null) {
                    assertThat(Thread.currentThread().isVirtual()).isTrue();
                    tokens.accept("first");
                    // Only the HTTP client receiving this token can release the producer.
                    if (!finish.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("SSE was buffered");
                    tokens.accept("second");
                }
                return AgentResponse.forConversation("session").complete("firstsecond");
            });
            return agents;
        }
    }
}
