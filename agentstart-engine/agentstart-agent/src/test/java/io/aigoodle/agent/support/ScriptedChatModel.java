package io.aigoodle.agent.support;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.ai.chat.*;
import java.util.List;
import java.util.function.Function;
import reactor.core.publisher.Flux;

public class ScriptedChatModel implements ChatModel {
    private final Function<String, String> responder;

    public ScriptedChatModel(Function<String, String> responder) {
        this.responder = responder;
    }

    public String getModelName() {
        return "scripted";
    }

    public Flux<ChatResponse> stream(List<ChatMessage> messages, List<ToolSchema> tools, ChatOptions options) {
        return Flux.defer(() -> Flux.just(ChatResponse.builder()
                .content(List.of(TextBlock.builder()
                        .text(responder.apply(
                                messages.isEmpty() ? "" : messages.getLast().getTextContent()))
                        .build()))
                .build()));
    }
}
