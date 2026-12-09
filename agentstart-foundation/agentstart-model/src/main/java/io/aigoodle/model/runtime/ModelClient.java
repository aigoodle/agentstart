package io.aigoodle.model.runtime;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import java.util.*;
import reactor.core.publisher.Flux;

/** Platform prompt facade over the configured ChatModel. It does not run an agent or execute tools. */
public final class ModelClient {
    private final ChatModel model;

    public ModelClient(ChatModel model) {
        this.model = Objects.requireNonNull(model);
    }

    public static ModelClient create(ChatModel model) {
        return new ModelClient(model);
    }

    public ChatModel model() {
        return model;
    }

    public Request prompt() {
        return new Request();
    }

    public static ChatMessage message(MessageRole role, String text) {
        return ChatMessage.builder()
                .role(role)
                .textContent(text == null ? "" : text)
                .build();
    }

    public static String text(ChatResponse response) {
        if (response == null || response.getContent() == null) return "";
        return response.getContent().stream()
                .filter(TextBlock.class::isInstance)
                .map(TextBlock.class::cast)
                .map(TextBlock::getText)
                .collect(java.util.stream.Collectors.joining());
    }

    public final class Request {
        private final List<ChatMessage> messages = new ArrayList<>();
        private ChatOptions options;

        public Request system(String value) {
            messages.add(message(MessageRole.SYSTEM, value));
            return this;
        }

        public Request user(String value) {
            messages.add(message(MessageRole.USER, value));
            return this;
        }

        public Request messages(ChatMessage... values) {
            return messages(List.of(values));
        }

        public Request messages(List<ChatMessage> values) {
            messages.addAll(values);
            return this;
        }

        public Request options(ChatOptions value) {
            options = value;
            return this;
        }

        public Flux<ChatResponse> stream() {
            List<ChatMessage> snapshot = List.copyOf(messages);
            var configured = options;
            return Flux.defer(() -> model.stream(snapshot, List.of(), configured));
        }

        public Result call() {
            // Usage frames can arrive after the last text frame. Consume the same single subscription.
            var contents = new ArrayList<ContentBlock>();
            var usage = new java.util.concurrent.atomic.AtomicReference<ChatUsage>();
            var last = new java.util.concurrent.atomic.AtomicReference<ChatResponse>();
            var responseId = new java.util.concurrent.atomic.AtomicReference<String>();
            var finish = new java.util.concurrent.atomic.AtomicReference<String>();
            var metadata = new LinkedHashMap<String, Object>();
            stream()
                    .doOnNext(chunk -> {
                        last.set(chunk);
                        if (chunk.getId() != null) responseId.set(chunk.getId());
                        if (chunk.getFinishReason() != null) finish.set(chunk.getFinishReason());
                        metadata.putAll(chunk.getMetadata());
                        if (chunk.getContent() != null) contents.addAll(chunk.getContent());
                        if (chunk.getUsage() != null) usage.set(chunk.getUsage());
                    })
                    .blockLast();
            if (last.get() == null) throw new IllegalStateException("ChatModel completed without a response");
            return new Result(ChatResponse.builder()
                    .id(responseId.get())
                    .metadata(metadata)
                    .content(List.copyOf(contents))
                    .usage(usage.get())
                    .finishReason(finish.get())
                    .build());
        }
    }

    public record Result(ChatResponse chatResponse) {
        public String content() {
            return text(chatResponse);
        }
    }
}
