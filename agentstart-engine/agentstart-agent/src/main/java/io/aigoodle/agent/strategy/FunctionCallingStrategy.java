package io.aigoodle.agent.strategy;

import io.aigoodle.agent.api.*;

/** Platform strategy selection; tool iteration belongs to an installed runtime adapter. */
public class FunctionCallingStrategy implements AgentStrategy {
    private final AgentFunctionCallingExecutor executor;

    public FunctionCallingStrategy(AgentFunctionCallingExecutor executor) {
        this.executor = executor;
    }

    public FunctionCallingStrategy() {
        this((context, response) -> {
            throw new IllegalStateException("No function-calling runtime adapter is installed");
        });
    }

    public AgentStrategyType type() {
        return AgentStrategyType.FUNCTION_CALLING;
    }

    public AgentResponse run(AgentRunContext context) {
        context.checkActive();
        var response = AgentResponse.forConversation(context.getConversationId());
        String text = executor.exchange(context, response);
        context.checkActive();
        response.complete(text);
        var step = AgentStep.of(AgentStep.Kind.FINAL, text);
        response.addStep(step);
        context.publishStep(step);
        return response;
    }
}
