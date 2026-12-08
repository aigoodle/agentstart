package io.aigoodle.observability.tracing;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.*;
import reactor.core.publisher.Sinks;

class TracingChatModelTest {
    ChatResponse chunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @Test
    void delayedSubscriptionRetainsLlmParentAndCapturesFullOutputAndOneFirstToken() {
        List<RunUpdate> updates = new CopyOnWriteArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var delegate = mock(ChatModel.class);
        var source = Sinks.many().unicast().<ChatResponse>onBackpressureBuffer();
        when(delegate.stream(any(Prompt.class))).thenReturn(source.asFlux());
        var model = new TracingChatModel(delegate, tracer, "provider", "model");
        var parent = tracer.start("llm-node", RunType.chain, Map.of(), Map.of("tenant_id", "t", "app_id", "a"));
        reactor.core.publisher.Flux<ChatResponse> stream;
        try (var scope = ObservationContext.open(parent.context())) {
            stream = model.stream(
                    new Prompt(List.of(new SystemMessage("resolved context"), new UserMessage("question"))));
        }
        assertThat(updates).noneMatch(u -> u.run().runType() == RunType.llm);
        var answer = tracer.start("answer", RunType.chain, Map.of(), Map.of("tenant_id", "t"));
        reactor.core.Disposable subscription;
        try (var scope = ObservationContext.open(answer.context())) {
            subscription = stream.subscribe();
        }
        source.tryEmitNext(chunk("first")).orThrow();
        source.tryEmitNext(chunk("second")).orThrow();
        source.tryEmitComplete().orThrow();
        var modelRun = updates.stream()
                .filter(u -> u.run().runType() == RunType.llm)
                .toList()
                .getLast()
                .run();
        assertThat(modelRun.parentRunId()).isEqualTo(parent.context().runId());
        assertThat(modelRun.outputs().get("messages"))
                .isEqualTo(List.of(Map.of("role", "assistant", "content", "firstsecond")));
        assertThat(modelRun.events()).hasSize(1);
        assertThat(modelRun.events().getFirst().name()).isEqualTo("new_token");
        assertThat(modelRun.endTime()).isNotNull();
        assertThat(modelRun.outputs()).doesNotContainKey("usage_metadata");
        assertThat(modelRun.inputs().get("messages"))
                .isEqualTo(List.of(
                        Map.of("role", "system", "content", "resolved context"),
                        Map.of("role", "user", "content", "question")));
        verify(delegate, times(1)).stream(any(Prompt.class));
        subscription.dispose();
        parent.success();
        answer.success();
    }

    @Test
    void recordsProviderUsageAndConfiguredCostsWithoutInventingUnknownUsage() {
        List<RunUpdate> updates = new ArrayList<>();
        var delegate = mock(ChatModel.class);
        var response = new ChatResponse(
                List.of(new Generation(new AssistantMessage("answer"))),
                org.springframework.ai.chat.metadata.ChatResponseMetadata.builder()
                        .usage(new org.springframework.ai.chat.metadata.DefaultUsage(10, 5, 15))
                        .build());
        when(delegate.call(any(Prompt.class))).thenReturn(response);
        var pricing = new io.aigoodle.observability.config.ObservabilityProperties();
        pricing.setPricing(Map.of("m", new io.aigoodle.observability.config.ObservabilityProperties.ModelPrice(1, 2)));
        var model = new TracingChatModel(delegate, new DefaultObservationTracer(updates::addAll), "p", "m")
                .withPricing(pricing);
        assertThat(model.call(new Prompt("q"))).isSameAs(response);
        var usage = (Map<?, ?>) updates.getLast().run().outputs().get("usage_metadata");
        assertThat(usage.get("input_tokens")).isEqualTo(10);
        assertThat(usage.get("total_tokens")).isEqualTo(15);
        assertThat((java.math.BigDecimal) usage.get("total_cost")).isEqualByComparingTo("0.02");
        assertThat(updates.getLast().run().metadata()).containsEntry("cost_source", "configured_estimate");
    }

    @Test
    void capturesPartialOutputOnCancellationAndErrorWithoutChangingSignals() {
        for (boolean failure : List.of(false, true)) {
            List<RunUpdate> updates = new ArrayList<>();
            var tracer = new DefaultObservationTracer(updates::addAll);
            var delegate = mock(ChatModel.class);
            var source = Sinks.many().unicast().<ChatResponse>onBackpressureBuffer();
            when(delegate.stream(any(Prompt.class))).thenReturn(source.asFlux());
            var model = new TracingChatModel(delegate, tracer, "p", "m");
            List<Throwable> errors = new ArrayList<>();
            var subscription = model.stream(new Prompt("q")).subscribe(v -> {}, errors::add);
            source.tryEmitNext(chunk("partial")).orThrow();
            if (failure)
                source.tryEmitError(new IllegalStateException("upstream")).orThrow();
            else subscription.dispose();
            var run = updates.getLast().run();
            assertThat(run.status()).isEqualTo(failure ? "error" : "cancelled");
            assertThat(run.outputs().get("messages"))
                    .isEqualTo(List.of(Map.of("role", "assistant", "content", "partial")));
            assertThat(errors).hasSize(failure ? 1 : 0);
            assertThat(ObservationContext.current()).isNull();
        }
    }
}
