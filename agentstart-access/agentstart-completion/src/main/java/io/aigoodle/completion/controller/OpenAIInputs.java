package io.aigoodle.completion.controller;

import io.aigoodle.agent.api.AgentMessage;
import io.aigoodle.agent.api.ChatOverrides;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import java.util.ArrayList;
import java.util.Map;

/** Validate v1 requests before opening a conversation or a paid run. */
final class OpenAIInputs {
    private OpenAIInputs() {}

    static void prepare(OpenAIChatRequest request, String model, String appId) {
        String requested = request.getModel();
        if (requested == null) request.setModel(model);
        else if (!model.equals(requested)
                && !appId.equals(requested)
                && !"spring-agent".equals(requested)
                && !"app-runtime".equals(requested)) {
            throw OpenAIError.unknownModel();
        }
        request.setAppId(null);
        request.setWorkflowId(null);
        request.setDebug(null);
        if (request.getUnsupportedParameter() != null) {
            throw OpenAIError.invalid(request.getUnsupportedParameter(), "Unsupported chat parameter.");
        }
        if (request.getResponseFormat() != null && !Map.of("type", "text").equals(request.getResponseFormat())) {
            throw OpenAIError.invalid("response_format", "Only response_format.type=text is supported.");
        }
        if (request.getHumanInput() != null) {
            throw OpenAIError.invalid("human_input", "Resume interactive workflows in the application.");
        }
        if (request.getStreamOptions() != null && !request.streaming()) {
            throw OpenAIError.invalid("stream_options", "Stream options require stream=true.");
        }
        if (request.getTimeoutMillis() != null && request.getTimeoutMillis() <= 0) {
            throw OpenAIError.invalid("timeout_ms", "The timeout must be positive.");
        }
        range("temperature", request.getTemperature(), 0, 2);
        range("top_p", request.getTopP(), 0, 1);
        range("presence_penalty", request.getPresencePenalty(), -2, 2);
        range("frequency_penalty", request.getFrequencyPenalty(), -2, 2);
        Integer max = request.getMaxCompletionTokens();
        if (max != null && request.getMaxTokens() != null) {
            throw OpenAIError.invalid("max_completion_tokens", "Specify only one token limit.");
        }
        if (max == null) max = request.getMaxTokens();
        if (max != null && max <= 0) {
            throw OpenAIError.invalid(
                    request.getMaxTokens() == null ? "max_completion_tokens" : "max_tokens",
                    "The token limit must be positive.");
        }
        var stop = request.getStop();
        if (stop != null
                && (stop.isEmpty() || stop.size() > 4 || stop.stream().anyMatch(s -> s == null || s.isEmpty()))) {
            throw OpenAIError.invalid("stop", "Supply one to four nonempty stop sequences.");
        }
        var messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            throw OpenAIError.invalid("messages", "At least one user message is required.");
        }
        var history = new ArrayList<AgentMessage>();
        for (int i = 0; i < messages.size(); i++) {
            var message = messages.get(i);
            if (message == null || message.getRole() == null || message.getContent() == null) {
                throw OpenAIError.invalid("messages[" + i + "]", "Every message requires a role and text content.");
            }
            if (message.getUnsupportedParameter() != null) {
                throw OpenAIError.invalid(
                        "messages[" + i + "]." + message.getUnsupportedParameter(), "Unsupported message field.");
            }
            String content = message.getContent();
            if (i == messages.size() - 1) {
                if (!"user".equals(message.getRole()) || content.isBlank()) {
                    throw OpenAIError.invalid("messages", "The final message must be a nonempty user message.");
                }
                if (request.getData() != null
                        && request.getData().get("query") != null
                        && !content.equals(request.getData().get("query"))) {
                    throw OpenAIError.invalid("data.query", "The query must match the final user message.");
                }
                break;
            }
            history.add(
                    switch (message.getRole()) {
                        case "system", "developer" -> AgentMessage.system(content);
                        case "user" -> AgentMessage.user(content);
                        case "assistant" -> AgentMessage.assistant(content);
                        default -> throw OpenAIError.invalid("messages[" + i + "].role", "Unsupported chat role.");
                    });
        }
        var overrides = new ChatOverrides(
                history,
                request.getTemperature(),
                request.getTopP(),
                request.getMaxTokens(),
                stop,
                request.getPresencePenalty(),
                request.getFrequencyPenalty(),
                request.getMaxCompletionTokens());
        request.setChatOverrides(history.isEmpty() && !overrides.hasSettings() ? null : overrides);
    }

    private static void range(String name, Double value, int min, int max) {
        if (value != null && (!Double.isFinite(value) || value < min || value > max)) {
            throw OpenAIError.invalid(name, "Expected a number between " + min + " and " + max + ".");
        }
    }
}
