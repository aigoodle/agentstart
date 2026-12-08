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
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import io.aigoodle.workflow.node.builtin.*;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Sinks;

class WorkflowAnswerStreamingTest {
    @Test
    void chatSseEmitsAnswerDeltasBeforeCompletionWithoutRepeatingTheFinalAnswer() throws Exception {
        var source = Sinks.many().unicast().<String>onBackpressureBuffer();
        var subscribed = new CountDownLatch(1);
        var firstDelta = new CountDownLatch(1);
        NodeExecutor llm = new NodeExecutor() {
            public NodeType type() { return NodeType.LLM; }
            public NodeResult execute(NodeDef node, ExecutionContext context) {
                return NodeResult.of("text", new ChatFluxHandle(source.asFlux()
                        .doOnSubscribe(ignored -> subscribed.countDown())));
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
        var engine = new WorkflowEngine(new NodeExecutorRegistry(List.of(
                new StartNodeExecutor(), llm, new AnswerNodeExecutor(), new EndNodeExecutor())));
        var service = mock(WorkflowService.class);
        when(service.run(eq("app"), anyMap(), anyString(), any(), any())).thenAnswer(invocation -> {
            Map<String, Object> inputs = invocation.getArgument(1);
            Consumer<StepRecord> listener = invocation.getArgument(3);
            ChatStreamSink sink = invocation.getArgument(4);
            return engine.run(graph, inputs, invocation.getArgument(2), listener, sink);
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
                            && "第一段".equals(response.getChoices().getFirst().getDelta().getContent())) {
                        firstDelta.countDown();
                    }
                }).collectList().toFuture();
        try {
            assertThat(subscribed.await(2, TimeUnit.SECONDS)).isTrue();
            source.tryEmitNext("第一段").orThrow();
            assertThat(firstDelta.await(2, TimeUnit.SECONDS)).as("SSE delta must arrive before stream completion").isTrue();
            assertThat(eventsFuture.isDone()).isFalse();
            source.tryEmitNext("第二段").orThrow();
            source.tryEmitComplete().orThrow();
            var events = eventsFuture.get(3, TimeUnit.SECONDS);
            var chunks = events.stream().filter(event -> event.data() instanceof OpenAIChatResponse)
                    .map(event -> ((OpenAIChatResponse) event.data()).getChoices().getFirst().getDelta().getContent())
                    .filter(java.util.Objects::nonNull).toList();
            assertThat(chunks).containsExactly("第一段", "第二段");
            assertThat(events).extracting(event -> event.event()).contains("node_finished", "workflow_finished", "message_end");
        } finally {
            source.tryEmitComplete();
            eventsFuture.get(5, TimeUnit.SECONDS);
        }
    }
}
