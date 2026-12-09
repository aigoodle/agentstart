package io.aigoodle.ai.embedding;

public interface EmbeddingModel {
    String getModelName();

    int getDimensions();

    reactor.core.publisher.Mono<EmbeddingResponse> embed(io.aigoodle.ai.content.ContentBlock content);

    default reactor.core.publisher.Mono<EmbeddingResponse> embed(String text) {
        return embed(io.aigoodle.ai.content.TextBlock.builder().text(text).build());
    }
}
