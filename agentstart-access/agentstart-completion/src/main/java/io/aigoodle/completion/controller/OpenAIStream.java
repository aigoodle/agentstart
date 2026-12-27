package io.aigoodle.completion.controller;

import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.completion.dto.openai.OpenAIUsage;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/** Only typed message chunks cross this boundary. Platform events and their metadata stay internal. */
final class OpenAIStream {
    private OpenAIStream() {}

    static Flux<ServerSentEvent<Object>> adapt(OpenAIChatRequest request, Flux<ServerSentEvent<Object>> events) {
        long created = Instant.now().getEpochSecond();
        return events.concatMap(event -> project(request, event, created))
                .onErrorResume(
                        failure -> Flux.just(data(OpenAIError.from(failure).body())))
                .concatWithValues(data("[DONE]"));
    }

    private static Flux<ServerSentEvent<Object>> project(
            OpenAIChatRequest request, ServerSentEvent<Object> event, long created) {
        if ("error".equals(event.event())) {
            throw OpenAIError.failed(request.getConversationId(), null, null);
        }
        if ("workflow_paused".equals(event.event())) {
            var fields = event.data() instanceof Map<?, ?> pause ? pause : Map.of();
            throw OpenAIError.paused(
                    request.getConversationId(),
                    fields.get("run_id") instanceof String id ? id : null,
                    fields.get("usage") instanceof OpenAIUsage usage ? usage : null);
        }
        if (!"message".equals(event.event())
                || !(event.data() instanceof OpenAIChatResponse chunk)
                || !OpenAIChatResponse.OBJECT_CHUNK.equals(chunk.getObject())) {
            return Flux.empty();
        }
        if (chunk.getConversationId() == null) chunk.setConversationId(request.getConversationId());
        chunk.setCreated(created);
        OpenAIError.checkFinish(chunk);
        var usage = chunk.getUsage();
        chunk.setUsage(null);
        if (!request.includeUsage() || usage == null) return Flux.just(data(chunk));
        var summary = new OpenAIChatResponse();
        summary.setObject(chunk.getObject());
        summary.setCreated(chunk.getCreated());
        summary.setModel(chunk.getModel());
        summary.setId(chunk.getId());
        summary.setConversationId(chunk.getConversationId());
        summary.setRunId(chunk.getRunId());
        summary.setUsage(usage);
        return Flux.just(data(chunk), data(summary));
    }

    private static ServerSentEvent<Object> data(Object payload) {
        return ServerSentEvent.builder(payload).build();
    }
}
