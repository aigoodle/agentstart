package io.aigoodle.observability.metering;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.common.context.*;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.observability.api.LlmCallMeasurement;
import io.aigoodle.observability.service.LlmMetricsService;
import io.aigoodle.telemetry.api.ObservationTracer;
import java.util.*;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class ModelObservationTest {
    @Test
    void subscriptionsHaveIndependentUsageAndKeepOriginalAttributionAfterScopeCloses() {
        var metrics = mock(LlmMetricsService.class);
        var records = new ArrayList<LlmCallMeasurement>();
        when(metrics.record(any())).thenAnswer(call -> {
            records.add(call.getArgument(0));
            return null;
        });
        ChatModel raw = new ChatModel() {
            public String getModelName() {
                return "native";
            }

            public Flux<ChatResponse> stream(List<ChatMessage> messages, List<ToolSchema> tools, ChatOptions options) {
                return Flux.just(
                        ChatResponse.builder()
                                .content(List.of(
                                        TextBlock.builder().text("hello").build()))
                                .build(),
                        ChatResponse.builder()
                                .content(List.of())
                                .usage(ChatUsage.builder()
                                        .inputTokens(8)
                                        .outputTokens(2)
                                        .build())
                                .build());
            }
        };
        var model = ModelObservation.chat(
                raw,
                ModelEndpoint.builder()
                        .tenantId("credential-owner")
                        .providerName("native")
                        .modelName("native")
                        .build(),
                metrics,
                ObservationTracer.NOOP);
        var attribution = new ModelExecutionScope.Attribution("consumer", "app", "conversation", "run", "node");
        ModelExecutionScope.setCurrent(attribution);
        Flux<ChatResponse> stream;
        try {
            stream = model.stream(List.of(), List.of(), null);
        } finally {
            ModelExecutionScope.setCurrent(null);
        }
        stream.blockLast();
        stream.blockLast();
        assertEquals(2, records.size());
        for (var record : records) {
            assertEquals("consumer", record.tenantId());
            assertEquals("node", record.nodeId());
            assertEquals("run", record.runId());
            assertEquals(10, record.tokenUsage().totalTokens());
        }
    }
}
