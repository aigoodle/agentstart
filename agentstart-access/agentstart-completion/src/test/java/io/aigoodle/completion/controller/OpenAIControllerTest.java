package io.aigoodle.completion.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.entity.AppApiTokenEntity;
import io.aigoodle.agent.entity.AppConversationEntity;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppApiTokenService;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.completion.config.GoodleCompletionAutoConfiguration;
import io.aigoodle.completion.service.AppGenerateService;
import io.aigoodle.completion.service.ChatAccessService;
import io.aigoodle.completion.support.AppAccessResolver;
import io.aigoodle.completion.support.UserContextChatAccessPolicy;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.service.WorkflowService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** In-memory HTTP transport, real application routing, no vendor calls or database. */
class OpenAIControllerTest {
    private static final String BASE = "/agent-start/v1";
    private static final String AUTH = "Bearer fixture";
    private static final String MESSAGE = "\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]";
    private static final AgentUsage USAGE = new AgentUsage(21, 12, 3, 0, 4, 0, 1);
    private final AgentClient agents = mock(AgentClient.class);
    private final AgentClient.PreparedAgent prepared = mock(AgentClient.PreparedAgent.class);
    private final WorkflowService workflows = mock(WorkflowService.class);
    private final AppConversationService conversations = mock(AppConversationService.class);
    private final AppEntity app = new AppEntity();
    private final AgentResponse response =
            AgentResponse.forConversation("session").complete("answer");
    private WebTestClient client;

    @BeforeEach
    void setup() {
        app.setId("app-1");
        app.setTenantId("tenant-1");
        app.setAppCode("writer");
        app.setMode("agent");
        app.setEnableApi(true);
        app.setPublished(true);
        response.setRunId("run-1");
        response.setUsage(USAGE);
        var apps = mock(AppService.class);
        when(apps.require("app-1")).thenAnswer(call -> {
            assertAppIdentity();
            return app;
        });
        when(apps.requireForChat("tenant-1", "app-1")).thenReturn(app);
        var token = new AppApiTokenEntity();
        token.setId("key-id");
        token.setTenantId("tenant-1");
        token.setAppId("app-1");
        var tokens = mock(AppApiTokenService.class);
        when(tokens.findByToken("fixture")).thenReturn(token);
        var factory = new DefaultListableBeanFactory();
        factory.registerSingleton("tokens", tokens);
        factory.registerSingleton("workflows", workflows);
        factory.registerSingleton("conversations", conversations);
        var conversation = new AppConversationEntity();
        conversation.setFromSource("api");
        when(conversations.ensure(anyString(), eq("app-1"), eq("tenant-1"), anyString(), eq("api"), isNull()))
                .thenReturn(conversation);
        var workflowProvider = factory.getBeanProvider(WorkflowService.class);
        var generations = new AppGenerateService(
                apps,
                agents,
                workflowProvider,
                factory.getBeanProvider(AppConversationService.class),
                factory.getBeanProvider(io.aigoodle.memory.MemoryManager.class));
        var resolver = new AppAccessResolver(factory.getBeanProvider(AppApiTokenService.class));
        var policy = new UserContextChatAccessPolicy(new ChatAccessService(apps, workflowProvider));
        client = WebTestClient.bindToController(
                        new OpenAIController(generations, resolver, policy),
                        new ChatController(
                                generations,
                                resolver,
                                policy,
                                mock(io.aigoodle.completion.service.ConversationHistoryService.class)))
                .build();
        when(agents.prepare(eq("tenant-1"), eq("app-1"), isNull(), eq(false), any()))
                .thenReturn(prepared);
        when(prepared.run(any(), any())).thenAnswer(call -> {
            assertAppIdentity();
            Consumer<AgentStep> steps = call.getArgument(0);
            if (steps != null) steps.accept(AgentStep.action("secret-tool", "private-input", "hidden-thought"));
            Consumer<String> tokensSink = call.getArgument(1);
            if (tokensSink != null && response.isCompleted()) {
                tokensSink.accept("an");
                tokensSink.accept("swer");
            }
            return response;
        });
    }

    private static void assertAppIdentity() {
        assertThat(UserContextHolder.currentTenantId()).isEqualTo("tenant-1");
        assertThat(UserContextHolder.currentAppId()).isEqualTo("app-1");
        assertThat(UserContextHolder.currentPrincipalType()).isEqualTo(PrincipalType.APP_API_KEY);
    }

    @Test
    void autoConfigurationSkipsBothChatProtocolsWithoutCompleteRuntime() {
        var runner = new ReactiveWebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(GoodleCompletionAutoConfiguration.class));
        for (var candidate : List.of(
                runner,
                runner.withBean(AgentClient.class, () -> agents),
                runner.withBean(AppService.class, () -> mock(AppService.class)))) {
            candidate.run(context -> assertThat(context)
                    .hasNotFailed()
                    .doesNotHaveBean(AppGenerateService.class)
                    .doesNotHaveBean(ChatController.class)
                    .doesNotHaveBean(OpenAIController.class));
        }
    }

    @Test
    void autoConfigurationRegistersBothChatProtocols() {
        new ReactiveWebApplicationContextRunner()
                .withBean(AgentClient.class, () -> agents)
                .withBean(AppService.class, () -> mock(AppService.class))
                .withConfiguration(AutoConfigurations.of(GoodleCompletionAutoConfiguration.class))
                .run(context ->
                        assertThat(context).hasSingleBean(ChatController.class).hasSingleBean(OpenAIController.class));
    }

    @Test
    void exposesOnlyTheAuthorizedApplicationAndRejectsOtherModels() {
        models().expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.object")
                .isEqualTo("list")
                .jsonPath("$.data.length()")
                .isEqualTo(1)
                .jsonPath("$.data[0].object")
                .isEqualTo("model")
                .jsonPath("$.data[0].id")
                .isEqualTo("writer")
                .jsonPath("$.data[0].owned_by")
                .isEqualTo("agentstart");
        app.setAppCode(null);
        models().expectBody().jsonPath("$.data[0].id").isEqualTo("app-1");
        post("{\"model\":\"other\"," + MESSAGE + "}")
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("model_not_found");
        verifyNoInteractions(agents, workflows, conversations);
    }

    @Test
    void legacyPublicPathAlsoChecksKeyOwnershipAndFiltersEvents() {
        client.post()
                .uri("/agent-start/chat/completions/other")
                .header(HttpHeaders.AUTHORIZATION, AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{" + MESSAGE + "}")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("api_key_app_mismatch");
        verifyNoInteractions(agents);
        var bytes = client.post()
                .uri("/agent-start/chat/completions/app-1?debug=true")
                .header(HttpHeaders.AUTHORIZATION, AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"stream\":true," + MESSAGE + "}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBody();
        assertThat(new String(bytes, StandardCharsets.UTF_8))
                .containsOnlyOnce("[DONE]")
                .doesNotContain("event:", "secret-tool", "hidden-thought");
    }

    @Test
    void difyPreservesKeyIdentityForBothTransportsWithoutEmittingToolInputs() {
        var body = Map.of(
                "query",
                "hello",
                "response_mode",
                "blocking",
                "conversation_id",
                "session",
                "app_id",
                "other",
                "workflow_id",
                "draft");
        client.post()
                .uri("/agent-start/chat-messages")
                .header(HttpHeaders.AUTHORIZATION, AUTH)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.answer")
                .isEqualTo("answer");
        var raw = client.post()
                .uri("/agent-start/chat-messages")
                .header(HttpHeaders.AUTHORIZATION, AUTH)
                .bodyValue(Map.of("query", "hello", "conversation_id", "session"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBody();
        assertThat(new String(raw, StandardCharsets.UTF_8))
                .contains("agent_step", "message_end")
                .doesNotContain("private-input", "hidden-thought", "secret-tool");
    }

    @Test
    void distinguishesMissingKeyDisabledApplicationAndMalformedBody() {
        client.get()
                .uri(BASE + "/models")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .valueEquals(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("invalid_api_key");
        post("{")
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.error.type")
                .isEqualTo("invalid_request_error");
        app.setEnableApi(false);
        models().expectStatus().isForbidden();
        post("{" + MESSAGE + "}")
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("app_api_unavailable");
        verifyNoInteractions(agents, conversations);
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring-agent", "app-runtime", "app-1", "writer"})
    void blockingMapsOnlySafeFieldsAndNormalizesHistoryAndSettings(String alias) {
        post("""
                {"model":"%s","debug":true,"app_id":"other","workflow_id":"draft","conversation_id":"session",
                 "messages":[{"role":"system","content":"style"},{"role":"user","content":"first"},
                             {"role":"assistant","content":"old"},{"role":"user","content":[
                                 {"type":"text","text":"new "},{"type":"text","text":"question"}]}],
                 "temperature":0.3,"max_completion_tokens":120,"top_p":0.9,"stop":"END","response_format":{"type":"text"},
                 "frequency_penalty":0.5,"presence_penalty":-0.5,
                 "inputs":{"tone":"formal","_memory_owner_id":"untrusted"}}
                """
                        .formatted(alias))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.object")
                .isEqualTo("chat.completion")
                .jsonPath("$.choices[0].message.content")
                .isEqualTo("answer")
                .jsonPath("$.choices[0].finish_reason")
                .isEqualTo("stop")
                .jsonPath("$.conversation_id")
                .isEqualTo("session")
                .jsonPath("$.run_id")
                .isEqualTo("run-1")
                .jsonPath("$.usage.prompt_tokens")
                .isEqualTo(21)
                .jsonPath("$.usage.completion_tokens")
                .isEqualTo(12)
                .jsonPath("$.usage.total_tokens")
                .isEqualTo(33);
        var input = ArgumentCaptor.forClass(AgentRequest.class);
        verify(agents).prepare(eq("tenant-1"), eq("app-1"), isNull(), eq(false), input.capture());
        assertThat(input.getValue().getQuery()).isEqualTo("new question");
        assertThat(input.getValue().getVariables()).containsExactlyEntriesOf(Map.of("tone", "formal"));
        assertThat(input.getValue().getChatOverrides())
                .isEqualTo(new ChatOverrides(
                        List.of(
                                AgentMessage.system("style"),
                                AgentMessage.user("first"),
                                AgentMessage.assistant("old")),
                        0.3,
                        0.9,
                        null,
                        List.of("END"),
                        -0.5,
                        0.5,
                        120));
    }

    @Test
    void readsTextPartsAndOneStopSequence() {
        var request = new tools.jackson.databind.json.JsonMapper()
                .readValue(
                        """
                {"messages":[{"role":"user","content":[{"type":"text","text":"example"}]}],"stop":"END"}
                """,
                        io.aigoodle.completion.dto.openai.OpenAIChatRequest.class);
        assertThat(request.lastUserMessage()).isEqualTo("example");
        assertThat(request.getStop()).containsExactly("END");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"messages\":[{\"role\":\"assistant\",\"content\":\"no user\"}]}",
                "{\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"image_url\"}]}]}",
                "{\"tools\":[]," + MESSAGE + "}",
                "{\"data\":{\"query\":\"different\"}," + MESSAGE + "}",
                "{\"response_format\":{}," + MESSAGE + "}",
                "{\"response_format\":{\"type\":\"json_object\"}," + MESSAGE + "}",
                "{\"response_format\":{\"type\":\"text\",\"json_schema\":{}}," + MESSAGE + "}",
                "{\"temperature\":-1," + MESSAGE + "}",
                "{\"top_p\":2," + MESSAGE + "}",
                "{\"stop\":[\"\"]," + MESSAGE + "}",
                "{\"max_completion_tokens\":0," + MESSAGE + "}",
                "{\"max_tokens\":2,\"max_completion_tokens\":3," + MESSAGE + "}"
            })
    void rejectsUnsupportedParametersBeforeAnyRun(String json) {
        post(json)
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.error.type")
                .isEqualTo("invalid_request_error");
        verifyNoInteractions(agents, conversations);
    }

    @Test
    void failsClosedOnConversationConflictBeforeOpeningStream() {
        when(conversations.ensure("session", "app-1", "tenant-1", "hello", "api", null))
                .thenThrow(new PlatformException("conversation_id_conflict", "private", null));
        post("{\"conversation_id\":\"session\",\"stream\":true," + MESSAGE + "}")
                .expectStatus()
                .isEqualTo(409)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("conversation_id_conflict");
        verifyNoInteractions(agents);
    }

    @Test
    void refusesConsoleAndOtherOwnerSessionsButPreservesUnownedLegacyApiSessions() {
        var existing = new AppConversationEntity();
        existing.setFromSource("web");
        existing.setFromAccountId("console-account");
        when(conversations.ensure("session", "app-1", "tenant-1", "hello", "api", null))
                .thenReturn(existing);
        String body = "{\"conversation_id\":\"session\"," + MESSAGE + "}";
        post(body)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("conversation_id_conflict");
        existing.setFromSource("api");
        existing.setFromAccountId(null);
        existing.setFromEndUserId("another-owner");
        post(body).expectStatus().isEqualTo(409);
        verifyNoInteractions(agents);
        existing.setFromSource("web");
        existing.setFromEndUserId(null);
        post(body).expectStatus().isOk();
    }

    @Test
    void rejectsUnknownOwnershipOnStorageFailure() {
        when(conversations.ensure("session", "app-1", "tenant-1", "hello", "api", null))
                .thenThrow(new IllegalStateException("internal database diagnostics"));
        post("{\"conversation_id\":\"session\"," + MESSAGE + "}")
                .expectStatus()
                .isEqualTo(503)
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("conversation_unavailable");
        verifyNoInteractions(agents);
    }

    @Test
    void usesActualFinishReasonsAndOmitsUnmeasuredUsage() {
        response.setUsage(AgentUsage.ZERO);
        response.stopAfterMaxIterations(3);
        post("{" + MESSAGE + "}")
                .expectBody()
                .jsonPath("$.choices[0].finish_reason")
                .isEqualTo("length")
                .jsonPath("$.usage")
                .doesNotExist();
        response.awaitApproval(AgentResponse.PendingApproval.forTool("id", "tool", "secret"));
        post("{" + MESSAGE + "}")
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("interaction_required")
                .jsonPath("$.run_id")
                .isEqualTo("run-1");
        assertThat(stream()).contains("interaction_required").doesNotContain("secret", "tool_calls");
        response.setStatus(AgentResponse.Status.FAILED);
        response.setError("private diagnostics");
        response.setText("private diagnostics");
        post("{" + MESSAGE + "}")
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo("execution_failed");
        assertThat(stream())
                .contains("execution_failed")
                .doesNotContain("private diagnostics", "finish_reason\":\"error");
    }

    @Test
    void emitsOnlyDataChunksAndOneDoneWithOptionalUsage() {
        String body = stream();
        var chunks = body.lines()
                .filter(s -> s.startsWith("data:") && !s.contains("[DONE]"))
                .map(s -> JsonUtils.parseMap(s.substring(5).trim()))
                .toList();
        assertThat(chunks).hasSize(5).allMatch(c -> "chat.completion.chunk".equals(c.get("object")));
        assertThat(chunks)
                .extracting(c -> c.get("id"))
                .containsOnly(chunks.getFirst().get("id"));
        assertThat(chunks.getLast().get("choices")).isEqualTo(List.of());
        assertThat(chunks.getLast().get("run_id")).isEqualTo("run-1");
        assertThat(body)
                .contains(
                        "\"total_tokens\":33",
                        "\"finish_reason\":\"stop\"",
                        "\"content\":\"an\"",
                        "\"content\":\"swer\"")
                .doesNotContain("\"content\":\"answer\"");
        assertThat(raw("{\"stream\":true," + MESSAGE + "}")).doesNotContain("\"usage\":");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void workflowErrorAndPauseDoNotExposeDiagnosticsOrResumeTokens(boolean paused) {
        app.setMode("workflow");
        app.setWorkflowId("published");
        var step = new StepRecord();
        step.setNodeId("private-node");
        step.setNodeType(NodeType.LLM);
        step.setChatUsage(USAGE);
        var result = WorkflowRunResult.forRun("wf-run", List.of(step));
        if (paused)
            result.waiting(
                    "private-node",
                    new io.aigoodle.workflow.node.WorkflowWaitRequest(
                            NodeType.HUMAN_INPUT,
                            "interaction",
                            Map.of("x-access-token", "private-token"),
                            null,
                            null,
                            "private-resume"),
                    Map.of());
        else result.fail("private diagnostic", Map.of("answer", "private failure detail"));
        when(workflows.prepareChat(eq("tenant-1"), same(app), isNull(), anyString(), anyMap()))
                .thenAnswer(call ->
                        new WorkflowService.PreparedChat("published", call.getArgument(4), (listener, sink) -> result));
        var code = paused ? "interaction_required" : "execution_failed";
        post("{\"conversation_id\":\"session\"," + MESSAGE + "}")
                .expectStatus()
                .isEqualTo(paused ? 409 : 502)
                .expectBody()
                .jsonPath("$.error.code")
                .isEqualTo(code)
                .jsonPath("$.run_id")
                .isEqualTo("wf-run")
                .jsonPath("$.conversation_id")
                .isEqualTo("session")
                .jsonPath("$.usage.total_tokens")
                .isEqualTo(33);
        assertThat(stream()).contains(code, "wf-run", "\"total_tokens\":33").doesNotContain("private");
    }

    @ParameterizedTest
    @ValueSource(strings = {"workflow", "chatflow"})
    void workflowKeepsOnlyContentAndCarriesUsageAndOverrides(String mode) {
        app.setMode(mode);
        app.setWorkflowId("published");
        var step = new StepRecord();
        step.setNodeId("private-node");
        step.setNodeType(NodeType.LLM);
        step.setChatUsage(USAGE);
        step.setInputs(Map.of("prompt", "private prompt"));
        when(workflows.prepareChat(
                        eq("tenant-1"), same(app), isNull(), anyString(), anyMap(), any(ChatOverrides.class)))
                .thenAnswer(
                        call -> new WorkflowService.PreparedChat("published", call.getArgument(4), (listener, sink) -> {
                            if (listener != null) listener.accept(step);
                            return WorkflowRunResult.forRun("wf-run", List.of(step))
                                    .succeed(Map.of("answer", "result"));
                        }));
        String inputs = "\"max_tokens\":12,\"messages\":[{\"role\":\"user\",\"content\":\"first\"},"
                + "{\"role\":\"assistant\",\"content\":\"previous\"},{\"role\":\"user\",\"content\":\"current\"}]";
        String stream = raw("{\"stream\":true,\"stream_options\":{\"include_usage\":true}," + inputs + "}");
        assertThat(stream).contains("result", "wf-run", "\"total_tokens\":33").doesNotContain("private", "workflow_");
        post("{" + inputs + "}").expectBody().jsonPath("$.usage.total_tokens").isEqualTo(33);
        verify(workflows, times(2))
                .prepareChat(
                        eq("tenant-1"),
                        same(app),
                        isNull(),
                        anyString(),
                        argThat(values -> "current".equals(values.get("query"))),
                        eq(new ChatOverrides(
                                List.of(AgentMessage.user("first"), AgentMessage.assistant("previous")),
                                null,
                                null,
                                12,
                                null,
                                null,
                                null)));
    }

    private WebTestClient.ResponseSpec models() {
        return client.get()
                .uri(BASE + "/models")
                .header(HttpHeaders.AUTHORIZATION, AUTH)
                .exchange();
    }

    private WebTestClient.ResponseSpec post(String json) {
        return client.post()
                .uri(BASE + "/chat/completions")
                .header(HttpHeaders.AUTHORIZATION, AUTH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(json)
                .exchange();
    }

    private String stream() {
        return raw("{\"stream\":true,\"conversation_id\":\"session\",\"stream_options\":{\"include_usage\":true},"
                + MESSAGE + "}");
    }

    private String raw(String json) {
        byte[] bytes = post(json)
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)
                .expectBody()
                .returnResult()
                .getResponseBody();
        String raw = new String(bytes, StandardCharsets.UTF_8);
        assertThat(raw)
                .doesNotContain(
                        "event:",
                        "id:",
                        "private-input",
                        "hidden-thought",
                        "chat_finished",
                        "message_end",
                        "chat_started",
                        "secret-tool",
                        "node_finished")
                .containsOnlyOnce("[DONE]");
        assertThat(raw.trim()).endsWith("[DONE]");
        return raw;
    }
}
