package io.aigoodle.runtime.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.registry.ModelProviderRegistry;
import io.aigoodle.model.runtime.ChatModelDecorator;
import io.aigoodle.model.runtime.ModelInstanceFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class AgentModelGovernanceTest {
    @Test
    void agentCannotBypassPolicyOrCountDirectCallsTwice() {
        var provider = mock(ModelProvider.class);
        when(provider.getName()).thenReturn("demo");
        when(provider.implementationKey()).thenReturn("demo");
        var raw = mock(ChatModel.class);
        var guarded = mock(ChatModel.class);
        var direct = mock(ChatModel.class);
        when(provider.createChatModel(any())).thenReturn(raw);
        when(guarded.stream(any(), any(), any())).thenReturn(Flux.error(new SecurityException("blocked")));
        var endpoint = ModelEndpoint.builder()
                .modelType(ModelType.LLM)
                .providerName("demo")
                .id("test")
                .build();

        // 即使 Bean 注册顺序相反，直接调用的计量也必须位于公共治理链外层。
        ChatModelDecorator.DirectObservation observation = (model, ignored) -> {
            assertThat(model).isSameAs(guarded);
            return direct;
        };
        ChatModelDecorator policy = (model, ignored) -> {
            assertThat(model).isSameAs(raw);
            return guarded;
        };
        try (var factory =
                new ModelInstanceFactory(new ModelProviderRegistry(List.of(provider)), List.of(observation, policy))) {
            var instance = factory.getOrCreate(endpoint);
            assertThat(instance.getChatModel()).isSameAs(direct);
            var sdkModel = new AgentScopeModels().create(instance, Map.of());
            assertThatThrownBy(() -> sdkModel.stream(List.of(), List.of(), null).blockLast())
                    .isInstanceOf(SecurityException.class)
                    .hasMessage("blocked");
            verify(guarded).stream(any(), any(), any());
            verifyNoInteractions(raw, direct);
        }
    }

    @Test
    void runtimeDoesNotRequireTheMeteringDatabase() {
        assertThatThrownBy(() -> Class.forName("io.aigoodle.observability.service.LlmMetricsService"))
                .isInstanceOf(ClassNotFoundException.class);
    }
}
