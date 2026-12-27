package io.aigoodle.completion.controller;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.completion.dto.openai.OpenAIErrorResponse;
import io.aigoodle.completion.dto.openai.OpenAIUsage;
import io.aigoodle.completion.service.WorkflowChatGenerator;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.server.ServerWebInputException;

/** The public wire format deliberately does not forward arbitrary exception messages. */
final class OpenAIError extends RuntimeException {
    private final HttpStatus status;
    private final OpenAIErrorResponse body;

    private OpenAIError(HttpStatus status, String code, String param, String message) {
        this(status, code, param, message, null, null, null);
    }

    private OpenAIError(
            HttpStatus status,
            String code,
            String param,
            String message,
            String conversationId,
            String runId,
            OpenAIUsage usage) {
        super(message);
        this.status = status;
        String type =
                switch (status) {
                    case UNAUTHORIZED -> "authentication_error";
                    case FORBIDDEN -> "permission_error";
                    case TOO_MANY_REQUESTS -> "rate_limit_error";
                    default -> status.is5xxServerError() ? "server_error" : "invalid_request_error";
                };
        body = new OpenAIErrorResponse(
                new OpenAIErrorResponse.Error(message, type, code, param), conversationId, runId, usage);
    }

    HttpStatus status() {
        return status;
    }

    OpenAIErrorResponse body() {
        return body;
    }

    static OpenAIError invalid(String param, String message) {
        return new OpenAIError(HttpStatus.BAD_REQUEST, "invalid_parameter", param, message);
    }

    static OpenAIError unknownModel() {
        return new OpenAIError(
                HttpStatus.NOT_FOUND,
                "model_not_found",
                "model",
                "The requested model is not available for this API key.");
    }

    static OpenAIError failed(String conversation, String run, OpenAIUsage usage) {
        return new OpenAIError(
                HttpStatus.BAD_GATEWAY,
                "execution_failed",
                null,
                "The application could not complete this request.",
                conversation,
                run,
                usage);
    }

    static OpenAIError paused(String conversation, String run, OpenAIUsage usage) {
        return new OpenAIError(
                HttpStatus.CONFLICT,
                "interaction_required",
                null,
                "This run needs further interaction in the application.",
                conversation,
                run,
                usage);
    }

    static void checkFinish(OpenAIChatResponse response) {
        String reason = response.getChoices().getFirst().getFinishReason();
        if (reason == null || "stop".equals(reason) || "length".equals(reason)) return;
        if ("tool_calls".equals(reason)) {
            throw paused(response.getConversationId(), response.getRunId(), response.getUsage());
        }
        throw failed(response.getConversationId(), response.getRunId(), response.getUsage());
    }

    static OpenAIError from(Throwable failure) {
        if (failure instanceof OpenAIError error) return error;
        if (failure instanceof WorkflowChatGenerator.IncompleteRun run) {
            return "workflow_paused".equals(run.getCode())
                    ? paused(run.conversationId, run.runId, run.usage)
                    : failed(run.conversationId, run.runId, run.usage);
        }
        if (failure instanceof ServerWebInputException || failure instanceof HttpMessageNotReadableException) {
            return new OpenAIError(
                    HttpStatus.BAD_REQUEST,
                    "invalid_request",
                    null,
                    "Invalid request body. Use text messages with string content or text parts.");
        }
        if (failure instanceof PlatformException platform && platform.getCode() != null) {
            String code = platform.getCode();
            return switch (code) {
                case "invalid_api_key", "unauthorized", "authentication_required" -> new OpenAIError(
                        HttpStatus.UNAUTHORIZED, "invalid_api_key", null, "A valid application API key is required.");
                case "forbidden",
                        "app_api_unavailable",
                        "app_unavailable",
                        "api_key_app_mismatch",
                        "app_not_found",
                        "chat_access_policy_missing",
                        "agent_version_unavailable" -> new OpenAIError(
                        HttpStatus.FORBIDDEN, code, null, "This application is not available.");
                case "model_not_found" -> unknownModel();
                case "config_changed", "model_unavailable" -> new OpenAIError(
                        HttpStatus.CONFLICT, code, "data", "Refresh the application's invocation configuration.");
                case "conversation_id_conflict" -> new OpenAIError(
                        HttpStatus.CONFLICT,
                        code,
                        "conversation_id",
                        "The conversation belongs to a different application or caller. Start a new conversation.");
                case "conversation_unavailable" -> new OpenAIError(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        code,
                        "conversation_id",
                        "The conversation could not be verified.");
                case "invalid_parameter" -> invalid(null, platform.getMessage());
                case "workflow_paused" -> paused(null, null, null);
                case "rate_limited" -> new OpenAIError(
                        HttpStatus.TOO_MANY_REQUESTS, code, null, "Rate limit exceeded.");
                case "workflow_failed", "agent_run_failed", "upstream_unavailable" -> failed(null, null, null);
                default -> new OpenAIError(
                        HttpStatus.BAD_REQUEST, "invalid_request", null, "This application cannot accept the request.");
            };
        }
        if (failure instanceof IllegalArgumentException) return invalid(null, "Invalid request parameter.");
        return new OpenAIError(HttpStatus.INTERNAL_SERVER_ERROR, "server_error", null, "Internal server error.");
    }
}
