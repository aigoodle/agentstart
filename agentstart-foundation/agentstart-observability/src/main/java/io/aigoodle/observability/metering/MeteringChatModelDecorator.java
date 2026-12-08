package io.aigoodle.observability.metering;
import io.aigoodle.model.provider.ModelEndpoint;import io.aigoodle.model.runtime.ChatModelDecorator;import io.aigoodle.observability.api.ModelCallContext;import io.aigoodle.observability.service.LlmMetricsService;import org.springframework.ai.chat.model.ChatModel;
/** Preserves the existing usage accounting independently of the unified tracing switch. */
public class MeteringChatModelDecorator implements ChatModelDecorator {
 private final LlmMetricsService metricsService;
 public MeteringChatModelDecorator(LlmMetricsService metricsService){this.metricsService=metricsService;}
 public ChatModel decorate(ChatModel delegate,ModelEndpoint endpoint){return new MeteringChatModel(delegate,ModelCallContext.of(endpoint.getProviderName(),endpoint.getModelName()),metricsService);}
}
