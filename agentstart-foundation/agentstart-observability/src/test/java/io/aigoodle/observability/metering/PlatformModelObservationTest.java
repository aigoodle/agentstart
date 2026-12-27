package io.aigoodle.observability.metering;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.TextBlock;
import io.aigoodle.ai.embedding.*;
import io.aigoodle.common.context.ModelExecutionScope;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.observability.api.LlmCallMeasurement;
import io.aigoodle.observability.service.LlmMetricsService;
import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.DefaultObservationTracer;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.*;

class PlatformModelObservationTest {
    private static final ModelEndpoint ENDPOINT = ModelEndpoint.builder()
            .tenantId("t")
            .providerName("p")
            .modelName("m")
            .build();

    private static ChatResponse chunk(String text, ChatUsage usage) {
        return ChatResponse.builder()
                .content(List.of(TextBlock.builder().text(text).build()))
                .finishReason("stop")
                .usage(usage)
                .build();
    }

    @Test
    void chatOnlyExposesEffectiveNumericSettingsAndDoesNotAssumeUsage() {
        var updates = new ArrayList<RunUpdate>();
        var endpoint = ModelEndpoint.builder()
                .tenantId("t")
                .providerName("p")
                .modelName("m")
                .apiKey("private-key")
                .properties(Map.of(
                        "temperature",
                        0.9,
                        "top_p",
                        0.8,
                        "topK",
                        20,
                        "seed",
                        15,
                        "max_tokens",
                        50,
                        "extraBody",
                        Map.of("password", "private-body")))
                .build();
        var request = ChatOptions.builder()
                .temperature(0.1)
                .maxCompletionTokens(100)
                .presencePenalty(-0.25)
                .frequencyPenalty(0.0)
                .additionalBodyParam("stop", List.of("private-stop"))
                .build();
        var raw = mock(ChatModel.class);
        when(raw.stream(any(), any(), any())).thenReturn(Flux.just(chunk("text", null)));
        ModelObservation.chat(raw, endpoint, null, new DefaultObservationTracer(updates::addAll)).stream(
                        List.of(), List.of(), request)
                .blockLast();
        var run = updates.getLast().run();
        assertEquals("stop", run.metadata().get("finish_reason"));
        assertEquals(
                Map.of(
                        "temperature",
                        0.1,
                        "top_p",
                        0.8,
                        "top_k",
                        20,
                        "seed",
                        15L,
                        "max_tokens",
                        100,
                        "frequency_penalty",
                        0.0,
                        "presence_penalty",
                        -0.25),
                run.extra().get("invocation_params"));
        assertFalse(run.metadata().containsKey("usage"));
        assertFalse(run.metadata().containsKey("total_tokens"));
        assertFalse(updates.toString().contains("private-"));
    }

    @Test
    void embeddingReportsInputOnlyWhenProvided() {
        var updates = new ArrayList<RunUpdate>();
        var raw = mock(EmbeddingModel.class);
        var input = new TextBlock("words");
        when(raw.embed(input))
                .thenReturn(Mono.just(new EmbeddingResponse(
                        new double[2], EmbeddingUsage.builder().inputTokens(7).build())))
                .thenReturn(Mono.just(new EmbeddingResponse(new double[2], null)));
        var model = ModelObservation.embedding(raw, ENDPOINT, null, new DefaultObservationTracer(updates::addAll));
        model.embed(input).block();
        var run = updates.getLast().run();
        assertEquals(Map.of("input_tokens", 7), run.metadata().get("usage"));
        assertEquals(7, run.metadata().get("total_tokens"));
        model.embed(input).block();
        assertFalse(updates.getLast().run().metadata().containsKey("usage"));
        assertFalse(updates.getLast().run().metadata().containsKey("total_tokens"));
    }

    @Test
    void partialFailureRetainsUsageAndAttributionAcrossThreads() {
        var raw = mock(ChatModel.class);
        var metrics = mock(LlmMetricsService.class);
        when(raw.stream(any(), any(), any()))
                .thenReturn(Flux.concat(
                        Flux.just(chunk(
                                "partial",
                                ChatUsage.builder()
                                        .inputTokens(12)
                                        .outputTokens(3)
                                        .build())),
                        Flux.error(new IllegalStateException("provider failed"))));
        var model = ModelObservation.chat(raw, ENDPOINT, metrics, ObservationTracer.NOOP);
        Flux<ChatResponse> stream;
        try (var scope = ModelExecutionScope.open("t", "app", "conversation", "run", "node")) {
            stream = model.stream(
                    List.of(ChatMessage.builder()
                            .role(MessageRole.USER)
                            .textContent("original question")
                            .build()),
                    List.of(),
                    null);
        }
        assertThrows(IllegalStateException.class, () -> stream.subscribeOn(
                        reactor.core.scheduler.Schedulers.boundedElastic())
                .blockLast());
        var recorded = ArgumentCaptor.forClass(LlmCallMeasurement.class);
        verify(metrics).record(recorded.capture());
        var measurement = recorded.getValue();
        assertFalse(measurement.successful());
        assertEquals(15, measurement.tokenUsage().totalTokens());
        assertEquals("app", measurement.appId());
        assertEquals("conversation", measurement.conversationId());
        assertEquals("node", measurement.nodeId());
        assertTrue(measurement.inputJson().contains("original question"));
        assertTrue(measurement.outputJson().contains("partial"));
    }

    @Test
    void cancellationIsRecordedOnceAndFirstTokenKeepsItsOriginalParent() {
        var updates = new java.util.concurrent.CopyOnWriteArrayList<RunUpdate>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var raw = mock(ChatModel.class);
        var metrics = mock(LlmMetricsService.class);
        var source = Sinks.many().unicast().<ChatResponse>onBackpressureBuffer();
        when(raw.stream(any(), any(), any())).thenReturn(source.asFlux());
        var model = ModelObservation.chat(raw, ENDPOINT, metrics, tracer);
        var parent = tracer.start("node", RunType.chain, Map.of(), Map.of("tenant_id", "t"));
        Flux<ChatResponse> stream;
        try (var scope = ObservationContext.open(parent.context())) {
            stream = model.stream(List.of(), List.of(), null);
        }
        var subscription = stream.subscribe();
        source.tryEmitNext(chunk("one", null));
        source.tryEmitNext(chunk("two", null));
        subscription.dispose();
        var recorded = ArgumentCaptor.forClass(LlmCallMeasurement.class);
        verify(metrics).record(recorded.capture());
        assertFalse(recorded.getValue().successful());
        var terminal = updates.stream()
                .map(RunUpdate::run)
                .filter(run -> run.runType() == RunType.llm && run.endTime() != null)
                .reduce((first, last) -> last)
                .orElseThrow();
        assertEquals(parent.context().runId(), terminal.parentRunId());
        assertEquals(1, terminal.events().size());
        assertEquals("new_token", terminal.events().getFirst().name());
        assertTrue(terminal.outputs().toString().contains("one"));
        assertTrue(terminal.outputs().toString().contains("two"));
        parent.success();
    }

    @Test
    void imagePluginModelCallRecordsPayloadIdentityAndTraceOnSuccessAndFailure() {
        var updates = new java.util.concurrent.CopyOnWriteArrayList<RunUpdate>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var metrics = mock(LlmMetricsService.class);
        var raw = mock(io.aigoodle.model.image.ImageModel.class);
        var output = Map.<String, Object>of("imageUrl", "https://example.com/cat.png");
        when(raw.generate(any(), any(), any()))
                .thenReturn(output)
                .thenThrow(new IllegalStateException("image provider failed"));
        var model = ModelObservation.image(raw, ENDPOINT, metrics, tracer);
        var parent = tracer.start("image-plugin", RunType.tool, Map.of(), Map.of("tenant_id", "t"));
        try (var identity = ModelExecutionScope.open("t", "app", "conversation", "run", "node");
                var scope = ObservationContext.open(parent.context())) {
            assertSame(output, model.generate("draw a cat", List.of(), Map.of("size", "1024x1024")));
            assertThrows(IllegalStateException.class, () -> model.generate("draw a dog", List.of(), Map.of()));
        }
        var recorded = ArgumentCaptor.forClass(LlmCallMeasurement.class);
        verify(metrics, times(2)).record(recorded.capture());
        var success = recorded.getAllValues().getFirst();
        assertTrue(success.successful());
        assertEquals("app", success.appId());
        assertEquals("conversation", success.conversationId());
        assertEquals("run", success.runId());
        assertEquals("node", success.nodeId());
        assertTrue(success.inputJson().contains("draw a cat"));
        assertTrue(success.outputJson().contains("cat.png"));
        assertFalse(recorded.getValue().successful());
        assertEquals("IllegalStateException", recorded.getValue().errorType());
        var terminal = updates.stream()
                .map(RunUpdate::run)
                .filter(run -> run.runType() == RunType.llm && run.endTime() != null)
                .toList();
        assertEquals(2, terminal.size());
        assertTrue(terminal.stream().allMatch(run -> parent.context().runId().equals(run.parentRunId())));
        assertTrue(terminal.getLast().error().contains("image provider failed"));
        parent.success();
    }

    @Test
    void terminalUsageIsATotalRatherThanAnotherAdditiveChunk() {
        var raw = mock(ChatModel.class);
        var metrics = mock(LlmMetricsService.class);
        when(raw.stream(any(), any(), any()))
                .thenReturn(Flux.just(
                        chunk(
                                "answer",
                                ChatUsage.builder()
                                        .inputTokens(8)
                                        .outputTokens(1)
                                        .build()),
                        chunk(
                                "",
                                ChatUsage.builder()
                                        .inputTokens(8)
                                        .outputTokens(3)
                                        .cachedTokens(4)
                                        .build())));
        ModelObservation.chat(raw, ENDPOINT, metrics, ObservationTracer.NOOP).stream(List.of(), List.of(), null)
                .blockLast();
        var recorded = ArgumentCaptor.forClass(LlmCallMeasurement.class);
        verify(metrics).record(recorded.capture());
        assertEquals(11, recorded.getValue().tokenUsage().totalTokens());
    }
}
