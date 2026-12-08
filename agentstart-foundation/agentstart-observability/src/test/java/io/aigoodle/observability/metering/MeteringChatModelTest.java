package io.aigoodle.observability.metering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.aigoodle.observability.api.LlmCallMeasurement;
import io.aigoodle.observability.service.LlmMetricsService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

class MeteringChatModelTest {
    @Test
    void recordsPromptResponseAndKnownTokenUsageWhenAStreamFails() {
        ChatModel delegate = mock(ChatModel.class);
        LlmMetricsService metrics = mock(LlmMetricsService.class);
        var response = new org.springframework.ai.chat.model.ChatResponse(
                java.util.List.of(new org.springframework.ai.chat.model.Generation(
                        new org.springframework.ai.chat.messages.AssistantMessage("partial answer"))),
                org.springframework.ai.chat.metadata.ChatResponseMetadata.builder()
                        .usage(new org.springframework.ai.chat.metadata.DefaultUsage(12, 3, 15)).build());
        when(delegate.stream(any(Prompt.class))).thenReturn(Flux.concat(Flux.just(response), Flux.error(new IllegalStateException("broken"))));
        var model = new MeteringChatModel(delegate, "provider", "model", metrics);
        Flux<?> stream;
        try (var scope = io.aigoodle.common.context.ModelExecutionScope.open("tenant", "app", "conversation", "run", "llm")) {
            stream = model.stream(new Prompt("original question"));
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(stream::blockLast).isInstanceOf(IllegalStateException.class);
        var capture = ArgumentCaptor.forClass(LlmCallMeasurement.class);
        verify(metrics).record(capture.capture());
        var measured = capture.getValue();
        assertThat(measured.successful()).isFalse();
        assertThat(measured.tokenUsage().promptTokens()).isEqualTo(12);
        assertThat(measured.tokenUsage().completionTokens()).isEqualTo(3);
        assertThat(measured.inputJson()).contains("original question");
        assertThat(measured.outputJson()).contains("partial answer");
        assertThat(measured.appId()).isEqualTo("app");
        assertThat(measured.conversationId()).isEqualTo("conversation");
        assertThat(measured.runId()).isEqualTo("run");
        assertThat(measured.nodeId()).isEqualTo("llm");
    }


    @Test
    void streamKeepsAppAttributionAfterScopeClosesAndThreadChanges() {
        ChatModel delegate = mock(ChatModel.class);
        LlmMetricsService metrics = mock(LlmMetricsService.class);
        when(delegate.stream(any(Prompt.class))).thenReturn(Flux.empty());
        var model = new MeteringChatModel(delegate, "p", "m", metrics);
        Flux<?> stream;
        try (var scope = io.aigoodle.common.context.ModelExecutionScope.open("tenant-stream", "app-stream")) {
            stream = model.stream(mock(Prompt.class));
        }
        stream.subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic()).blockLast();
        var capture = ArgumentCaptor.forClass(LlmCallMeasurement.class);
        verify(metrics).record(capture.capture());
        assertThat(capture.getValue().appId()).isEqualTo("app-stream");
        assertThat(capture.getValue().tenantId()).isEqualTo("tenant-stream");
    }

    @Test
    void preservesProviderSpecificOptionsRequiredBySpringAi2ChatClient() {
        ChatModel delegate = mock(ChatModel.class);
        LlmMetricsService metricsService = mock(LlmMetricsService.class);
        OpenAiChatOptions options =
                OpenAiChatOptions.builder().model("qwen-plus").build();
        when(delegate.getOptions()).thenReturn(options);

        MeteringChatModel meteredModel = new MeteringChatModel(delegate, "qwen", "qwen-plus", metricsService);

        ChatOptions exposedOptions = meteredModel.getOptions();
        assertThat(exposedOptions).isSameAs(options);
        assertThat(exposedOptions.mutate().build()).isInstanceOf(OpenAiChatOptions.class);
    }

    @Test
    void recordsEachStreamSubscriptionIndependently() {
        ChatModel delegate = mock(ChatModel.class);
        LlmMetricsService metricsService = mock(LlmMetricsService.class);
        Prompt prompt = mock(Prompt.class);
        when(delegate.stream(prompt)).thenReturn(Flux.empty());
        MeteringChatModel meteredModel = new MeteringChatModel(delegate, "openai", "gpt-4o", metricsService);

        Flux<?> responseStream = meteredModel.stream(prompt);
        responseStream.blockLast();
        responseStream.blockLast();

        verify(delegate, times(2)).stream(prompt);
        verify(metricsService, times(2)).record(any(LlmCallMeasurement.class));
    }

    @Test
    void recordsCancelledStreamAsFailure() {
        ChatModel delegate = mock(ChatModel.class);
        LlmMetricsService metricsService = mock(LlmMetricsService.class);
        Prompt prompt = mock(Prompt.class);
        when(delegate.stream(prompt)).thenReturn(Flux.never());
        MeteringChatModel meteredModel = new MeteringChatModel(delegate, "openai", "gpt-4o", metricsService);

        Disposable subscription = meteredModel.stream(prompt).subscribe();
        subscription.dispose();

        ArgumentCaptor<LlmCallMeasurement> measurementCaptor = ArgumentCaptor.forClass(LlmCallMeasurement.class);
        verify(metricsService).record(measurementCaptor.capture());
        assertThat(measurementCaptor.getValue().successful()).isFalse();
        assertThat(measurementCaptor.getValue().errorType()).isEqualTo("CancellationException");
    }
}
