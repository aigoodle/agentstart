package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.completion.dto.openai.OpenAIMessage;
import io.aigoodle.workflow.chat.ChatFluxHandle;
import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import io.aigoodle.workflow.node.builtin.*;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Sinks;

class WorkflowAnswerStreamingTest {
    @Test
    void blockingChatWaitsForArtifactStorageBeforeReturningManagedJson() {
        var service = mock(WorkflowService.class);
        var waiting = io.aigoodle.workflow.engine.WorkflowRunResult.forRun("artifact-run", List.of())
                .waiting("image", new WorkflowWaitRequest(NodeType.SLEEP_UNTIL, "storage", Map.of(),
                        null, java.time.Instant.now(), null), Map.of());
        String uri = "/agent-start/artifacts/" + "a".repeat(64) + "/content";
        var outputs = Map.<String, Object>of("images", List.of(Map.of("artifactId", "a".repeat(64),
                "url", uri, "status", "READY")));
        var completed = io.aigoodle.workflow.engine.WorkflowRunResult.forRun("artifact-run", List.of()).succeed(outputs);
        when(service.prepareChat(anyString(), any(), any(), anyString(), anyMap()))
                .thenAnswer(call -> new WorkflowService.PreparedChat("app", call.getArgument(4),
                        (listener, sink) -> waiting));
        when(service.followAutomatic(eq("default"), eq(waiting), any(), any())).thenReturn(completed);
        var app = new AppEntity();
        app.setId("app"); app.setTenantId("default");
        var request = new OpenAIChatRequest();
        request.setDebug(true); request.setMessages(List.of(OpenAIMessage.user("生成图片")));
        var response = new WorkflowChatGenerator(service, null).generateBlocking(app, request);
        assertThat(response.getRunId()).isEqualTo("artifact-run");
        assertThat(response.getOutputs()).isEqualTo(outputs);
        assertThat(response.getChoices().getFirst().getMessage().getContent()).contains(uri).doesNotContain("status=READY");
        verify(service).followAutomatic(eq("default"), eq(waiting), any(), any());
    }

    @Test
    void chatSseEmitsAnswerDeltasBeforeCompletionWithoutRepeatingTheFinalAnswer() throws Exception {
        var source = Sinks.many().unicast().<String>onBackpressureBuffer();
        var subscribed = new CountDownLatch(1);
        var firstDelta = new CountDownLatch(1);
        NodeExecutor llm = new NodeExecutor() {
            public NodeType type() {
                return NodeType.LLM;
            }

            public NodeResult execute(NodeDef node, ExecutionContext context) {
                return NodeResult.of(
                        "text", new ChatFluxHandle(source.asFlux().doOnSubscribe(ignored -> subscribed.countDown())));
            }
        };
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("llm", NodeType.LLM));
        graph.addNode(NodeDef.of("answer", NodeType.ANSWER).with("answer", "{{#llm.text#}}"));
        graph.addNode(NodeDef.of("end", NodeType.END));
        graph.addEdge(EdgeDef.of("start", "llm"));
        graph.addEdge(EdgeDef.of("llm", "answer"));
        graph.addEdge(EdgeDef.of("answer", "end"));
        var engine = new WorkflowEngine(new NodeExecutorRegistry(
                List.of(new StartNodeExecutor(), llm, new AnswerNodeExecutor(), new EndNodeExecutor())));
        var service = mock(WorkflowService.class);
        when(service.prepareChat(anyString(), any(), any(), anyString(), anyMap())).thenAnswer(invocation -> {
            Map<String, Object> inputs = invocation.getArgument(4);
            String conversation = invocation.getArgument(3);
            return new WorkflowService.PreparedChat("app", inputs,
                    (listener, sink) -> engine.run(graph, inputs, conversation, listener, sink));
        });
        var app = new AppEntity();
        app.setId("app");
        app.setTenantId("default");
        var request = new OpenAIChatRequest();
        request.setDebug(true);
        request.setStream(true);
        request.setMessages(List.of(OpenAIMessage.user("你好")));
        var generator = new WorkflowChatGenerator(service, null);
        var eventsFuture = SseBridge.stream(emitter -> generator.generateStream(app, request, emitter))
                .doOnNext(event -> {
                    if (event.data() instanceof OpenAIChatResponse response
                            && "第一段"
                                    .equals(response.getChoices()
                                            .getFirst()
                                            .getDelta()
                                            .getContent())) {
                        firstDelta.countDown();
                    }
                })
                .collectList()
                .toFuture();
        try {
            assertThat(subscribed.await(2, TimeUnit.SECONDS)).isTrue();
            source.tryEmitNext("第一段").orThrow();
            assertThat(firstDelta.await(2, TimeUnit.SECONDS))
                    .as("SSE delta must arrive before stream completion")
                    .isTrue();
            assertThat(eventsFuture.isDone()).isFalse();
            source.tryEmitNext("第二段").orThrow();
            source.tryEmitComplete().orThrow();
            var events = eventsFuture.get(3, TimeUnit.SECONDS);
            var chunks = events.stream()
                    .filter(event -> event.data() instanceof OpenAIChatResponse)
                    .map(event -> ((OpenAIChatResponse) event.data())
                            .getChoices()
                            .getFirst()
                            .getDelta()
                            .getContent())
                    .filter(java.util.Objects::nonNull)
                    .toList();
            assertThat(chunks).containsExactly("第一段", "第二段");
            assertThat(events)
                    .extracting(event -> event.event())
                    .contains("node_finished", "workflow_finished", "message_end");
        } finally {
            source.tryEmitComplete();
            eventsFuture.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void workflowAppKeepsSseOpenDuringVideoWaitAndEmitsProgressBeforeFinalOutput() throws Exception {
        var service = mock(WorkflowService.class);
        var waiting = io.aigoodle.workflow.engine.WorkflowRunResult.forRun("video-run", List.of())
                .waiting(
                        "video",
                        new WorkflowWaitRequest(
                                NodeType.SLEEP_UNTIL,
                                "plugin:run:video",
                                Map.of(),
                                java.time.Instant.now().plusSeconds(30),
                                java.time.Instant.now().plusSeconds(2),
                                "internal"),
                        Map.of());
        when(service.prepareChat(anyString(), any(), any(), anyString(), anyMap()))
                .thenAnswer(call -> new WorkflowService.PreparedChat("app", call.getArgument(4),
                        (listener, sink) -> waiting));
        var sawProgress = new CountDownLatch(1);
        var completeVideo = new CountDownLatch(1);
        when(service.followAutomatic(anyString(), eq(waiting), any(), any())).thenAnswer(call -> {
            Consumer<io.aigoodle.workflow.service.WorkflowRunSnapshot> listener = call.getArgument(2);
            listener.accept(new io.aigoodle.workflow.service.WorkflowRunSnapshot(
                    waiting,
                    Map.of("run_id", "video-run", "node_id", "video", "status", "RUNNING", "message", "视频生成中")));
            assertThat(completeVideo.await(5, TimeUnit.SECONDS)).isTrue();
            return io.aigoodle.workflow.engine.WorkflowRunResult.forRun("video-run", List.of())
                    .succeed(Map.of("answer", "https://media.example/video.mp4"));
        });
        var app = new AppEntity();
        app.setId("app");
        app.setMode("workflow");
        app.setTenantId("default");
        var request = new OpenAIChatRequest();
        request.setStream(true);
        request.setMessages(List.of(OpenAIMessage.user("生成视频")));
        var future = SseBridge.stream(
                        emitter -> new WorkflowChatGenerator(service, null).generateStream(app, request, emitter))
                .doOnNext(event -> {
                    if ("node_progress".equals(event.event())) sawProgress.countDown();
                })
                .collectList()
                .toFuture();
        assertThat(sawProgress.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(future.isDone()).isFalse();
        completeVideo.countDown();
        var events = future.get(5, TimeUnit.SECONDS);
        assertThat(events)
                .extracting(event -> event.event())
                .contains("node_progress", "workflow_finished", "message_end")
                .doesNotContain("human_input_required", "workflow_paused");
        assertThat(events.stream()
                        .filter(event -> event.data() instanceof OpenAIChatResponse)
                        .map(event -> ((OpenAIChatResponse) event.data())
                                .getChoices()
                                .getFirst()
                                .getDelta()
                                .getContent())
                        .filter(java.util.Objects::nonNull))
                .contains("https://media.example/video.mp4");
    }
}
