package io.aigoodle.workflow.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.chat.ChatResponse;
import io.aigoodle.ai.content.TextBlock;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.builtin.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Sinks;

class AnswerLiveStreamingTest {
    @Test
    void forwardsFirstTokenBeforeModelCompletesAndRecordsFinalAnswerInput() throws Exception {
        var source = Sinks.many().unicast().<ChatResponse>onBackpressureBuffer();
        var subscribed = new CountDownLatch(1);
        var firstToken = new CountDownLatch(1);
        var subscriptions = new AtomicInteger();
        var tokens = new CopyOnWriteArrayList<String>();
        var models = mock(ModelService.class);
        var model = mock(ChatModel.class);
        when(models.getChatModel(anyString(), eq("model"))).thenReturn(model);
        when(model.stream(anyList(), anyList(), nullable(io.aigoodle.ai.chat.ChatOptions.class)))
                .thenReturn(source.asFlux().doOnSubscribe(ignored -> {
                    subscriptions.incrementAndGet();
                    subscribed.countDown();
                }));
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("llm", NodeType.LLM)
                .with("modelId", "model")
                .with("userPrompt", Map.of("text", "{{#sys.query#}}")));
        graph.addNode(NodeDef.of("answer", NodeType.ANSWER).with("answer", "前缀：{{#llm.text#}}。"));
        graph.addNode(NodeDef.of("end", NodeType.END));
        graph.addEdge(EdgeDef.of("start", "llm"));
        graph.addEdge(EdgeDef.of("llm", "answer"));
        graph.addEdge(EdgeDef.of("answer", "end"));
        var engine = new WorkflowEngine(new NodeExecutorRegistry(List.of(
                new StartNodeExecutor(),
                new LlmNodeExecutor(models),
                new AnswerNodeExecutor(),
                new EndNodeExecutor())));
        var sink = new ChatStreamSink(token -> {
            tokens.add(token);
            if ("你".equals(token)) firstToken.countDown();
        });
        var resultFuture =
                CompletableFuture.supplyAsync(() -> engine.run(graph, Map.of("query", "问候"), null, null, sink));
        try {
            assertThat(subscribed.await(2, TimeUnit.SECONDS)).isTrue();
            source.tryEmitNext(delta("你")).orThrow();
            assertThat(firstToken.await(2, TimeUnit.SECONDS))
                    .as("first token must reach the consumer while the model stream is still open")
                    .isTrue();
            assertThat(resultFuture.isDone()).isFalse();
            source.tryEmitNext(delta("好")).orThrow();
            source.tryEmitComplete().orThrow();

            var result = resultFuture.get(3, TimeUnit.SECONDS);
            assertThat(result.isSuccess()).as(result.getError()).isTrue();
            assertThat(tokens).containsExactly("前缀：", "你", "好", "。");
            assertThat(sink.accumulated()).isEqualTo("前缀：你好。");
            assertThat(subscriptions.get()).isEqualTo(1);
            var answer = result.getSteps().stream()
                    .filter(step -> "answer".equals(step.getNodeId()))
                    .findFirst()
                    .orElseThrow();
            assertThat(answer.getInputs()).containsEntry("answer", "前缀：你好。");
            assertThat(answer.getOutputs()).containsEntry("answer", "前缀：你好。");
        } finally {
            source.tryEmitComplete();
            resultFuture.get(5, TimeUnit.SECONDS);
        }
    }

    private static ChatResponse delta(String text) {
        return ChatResponse.builder()
                .content(List.of(TextBlock.builder().text(text).build()))
                .build();
    }
}
