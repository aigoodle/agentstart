package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.*;
import io.aigoodle.memory.*;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class WorkflowAnswerMemoryTest {
    private StepRecord reply(String id, String text, Boolean enabled) {
        var node = NodeDef.of(id, NodeType.ANSWER);
        if (enabled != null) node.with("recordToMemory", enabled);
        return StepRecord.completed(node, NodeResult.of("answer", text), 1);
    }

    @Test
    void blockingAndStreamingKeepFullResponsesButOnlyRememberOptedInReplies() {
        for (boolean streaming : List.of(false, true)) {
            for (boolean allDisabled : List.of(false, true)) {
                var result = WorkflowRunResult.forRun(
                                "run",
                                List.of(
                                        reply("hidden", "不入记忆", false),
                                        reply("kept", "正常回复", allDisabled ? false : null)))
                        .succeed(Map.of("answer", "不入记忆正常回复"));
                var service = mock(WorkflowService.class);
                when(service.prepareChat(anyString(), any(), any(), eq("conversation"), anyMap()))
                        .thenAnswer(call -> new WorkflowService.PreparedChat("app", call.getArgument(4),
                                (listener, sink) -> result));
                var memory = mock(MemoryManager.class, CALLS_REAL_METHODS);
                var generator = new WorkflowChatGenerator(service, memory);
                var app = new AppEntity();
                app.setId("app");
                app.setTenantId("default");
                var request = new OpenAIChatRequest();
                request.setConversationId("conversation");
                request.setMessages(List.of(OpenAIMessage.user("question")));
                if (streaming) {
                    var events = SseBridge.stream(emitter -> generator.generateStream(app, request, emitter))
                            .collectList()
                            .block();
                    String visible = events.stream()
                            .map(event -> event.data())
                            .filter(OpenAIChatResponse.class::isInstance)
                            .map(OpenAIChatResponse.class::cast)
                            .map(response ->
                                    response.getChoices().getFirst().getDelta().getContent())
                            .filter(Objects::nonNull)
                            .collect(java.util.stream.Collectors.joining());
                    assertThat(visible).isEqualTo("不入记忆正常回复");
                } else {
                    assertThat(generator
                                    .generateBlocking(app, request)
                                    .getChoices()
                                    .getFirst()
                                    .getMessage()
                                    .getContent())
                            .isEqualTo("不入记忆正常回复");
                }
                var writes = ArgumentCaptor.forClass(MemoryWrite.class);
                verify(memory, times(allDisabled ? 3 : 6)).remember(writes.capture());
                assertThat(writes.getAllValues())
                        .filteredOn(write -> write.role() == MemoryRole.USER)
                        .extracting(MemoryWrite::content)
                        .containsExactly("question", "question", "question");
                var assistant = writes.getAllValues().stream()
                        .filter(write -> write.role() == MemoryRole.ASSISTANT)
                        .toList();
                assertThat(assistant).hasSize(allDisabled ? 0 : 3);
                assertThat(assistant).allMatch(write -> write.content().equals("正常回复"));
            }
        }
    }

    @Test
    void defaultAndSerializedFlagsPreserveCompatibilityWithoutEndOutputFallbackLeaks() {
        var legacy = reply("legacy", "legacy", null);
        legacy.setRecordToMemory(null);
        var result = WorkflowRunResult.forRun("run", List.of(legacy)).succeed(Map.of());
        assertThat(result.answerForMemory("legacy")).isEqualTo("legacy");
        result.setSteps(List.of(reply("off", "hidden", false)));
        result.setOutputs(Map.of("answer", "hidden"));
        var restored = io.aigoodle.common.util.JsonUtils.parse(
                io.aigoodle.common.util.JsonUtils.toJson(result), WorkflowRunResult.class);
        assertThat(restored.answer()).isEqualTo("hidden");
        assertThat(restored.answerForMemory("hidden")).isEmpty();
        var failed = reply("failed", "partial", false);
        failed.setFailed(true);
        result.setSteps(List.of(failed));
        assertThat(result.answerForMemory("partial")).isEmpty();
        result.setSteps(List.of());
        assertThat(result.answerForMemory("end-only")).isEqualTo("end-only");
    }

    @Test
    void humanInputFormRemainsRecoverableWhenPrecedingReplyOptsOut() {
        var result = WorkflowRunResult.forRun(
                        "run", List.of(reply("hidden", "hidden", false), reply("kept", "kept", true)))
                .waiting(
                        "human",
                        new WorkflowWaitRequest(NodeType.HUMAN_INPUT, "human", Map.of(), null, null, "token"),
                        Map.of());
        var app = new AppEntity();
        app.setId("app");
        var request = new OpenAIChatRequest();
        SseBridge.stream(emitter -> {
                    var session = new WorkflowStreamSession(
                            app, request, new WorkflowChatContext("app", "conversation", Map.of()), emitter);
                    session.sink().push("hiddenkept");
                    var displayed = session.complete(result);
                    assertThat(displayed).contains("hiddenkept", "<human-input");
                    assertThat(session.answerForMemory(result, displayed))
                            .startsWith("kept<human-input")
                            .doesNotContain("hidden");
                })
                .collectList()
                .block();
    }
}
