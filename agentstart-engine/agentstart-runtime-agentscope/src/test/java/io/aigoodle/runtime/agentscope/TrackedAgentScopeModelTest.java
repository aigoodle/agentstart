package io.aigoodle.runtime.agentscope;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.aigoodle.common.context.ModelExecutionScope;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.telemetry.api.RunUpdate;
import io.aigoodle.telemetry.core.DefaultObservationTracer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class TrackedAgentScopeModelTest {
    @Test
    void capturesOnlyEffectiveNumericSettingsAndLeavesMissingUsageUnknown() {
        var updates = new ArrayList<RunUpdate>();
        var raw = mock(Model.class);
        when(raw.getModelName()).thenReturn("model");
        when(raw.stream(any(), any(), any()))
                .thenReturn(Flux.just(ChatResponse.builder()
                        .content(List.of(NativeTestModels.text("ok")))
                        .build()));
        var endpoint = ModelEndpoint.builder()
                .providerName("provider")
                .apiKey("private-key")
                .properties(Map.of(
                        "temperature",
                        0.9,
                        "seed",
                        123,
                        "max_tokens",
                        45,
                        "extraBody",
                        Map.of("trace", "private-body")))
                .build();
        var agent = Map.<String, Object>of(
                "temperature", 0.6, "top_k", 20, "presencePenalty", -0.3, "stop", "private-stop");
        var options = GenerateOptions.builder()
                .temperature(0.2)
                .topP(0.75)
                .frequencyPenalty(0.5)
                .maxCompletionTokens(65)
                .additionalBodyParam("authorization", "private-auth")
                .build();
        var model = new TrackedAgentScopeModel(
                raw,
                endpoint,
                agent,
                new AgentScopeCallBudget(1, 0),
                null,
                null,
                new DefaultObservationTracer(updates::addAll),
                new ModelExecutionScope.Attribution("t", "app", "conversation", "run", "node"));
        model.stream(List.of(), List.of(), options).blockLast();
        verify(raw).stream(any(), any(), same(options));
        var run = updates.getLast().run();
        assertEquals(
                Map.of(
                        "temperature",
                        0.2,
                        "top_p",
                        0.75,
                        "top_k",
                        20,
                        "max_tokens",
                        65,
                        "seed",
                        123L,
                        "frequency_penalty",
                        0.5,
                        "presence_penalty",
                        -0.3),
                run.extra().get("invocation_params"));
        assertFalse(run.metadata().containsKey("usage"));
        assertFalse(run.metadata().containsKey("total_tokens"));
        assertFalse(updates.toString().contains("private-"));
    }
}
