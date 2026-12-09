package io.aigoodle.observability.support;

import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.AbstractModelProvider;
import io.aigoodle.model.provider.CredentialSchema;
import io.aigoodle.model.provider.ModelEndpoint;
import java.util.Set;

/**
 * Test provider whose chat model returns a fixed completion WITH token usage
 * (prompt=12, completion=8), so metering can be verified deterministically offline.
 */
public class UsageChatProvider extends AbstractModelProvider {

    @Override
    public String getName() {
        return "scripted";
    }

    @Override
    public Set<ModelType> supportedModelTypes() {
        return Set.of(ModelType.LLM);
    }

    @Override
    public CredentialSchema credentialSchema() {
        return CredentialSchema.of();
    }

    @Override
    public io.aigoodle.ai.chat.ChatModel createChatModel(ModelEndpoint endpoint) {
        return new io.aigoodle.ai.chat.ChatModel() {
            public String getModelName() {
                return endpoint.getModelName();
            }

            public reactor.core.publisher.Flux<io.aigoodle.ai.chat.ChatResponse> stream(
                    java.util.List<io.aigoodle.ai.chat.ChatMessage> messages,
                    java.util.List<io.aigoodle.ai.chat.ToolSchema> tools,
                    io.aigoodle.ai.chat.ChatOptions options) {
                return reactor.core.publisher.Flux.just(io.aigoodle.ai.chat.ChatResponse.builder()
                        .content(java.util.List.of(io.aigoodle.ai.content.TextBlock.builder()
                                .text("ok")
                                .build()))
                        .usage(io.aigoodle.ai.chat.ChatUsage.builder()
                                .inputTokens(12)
                                .outputTokens(8)
                                .build())
                        .build());
            }
        };
    }
}
