package io.aigoodle.observability.metering;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.TextBlock;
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
                .usage(usage)
                .build();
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
