package io.aigoodle.agent.strategy;
/** Platform strategy SPI. Orchestration adapters supply function-call execution. */
@FunctionalInterface
public interface AgentFunctionCallingExecutor {
    String exchange(AgentRunContext context, io.aigoodle.agent.api.AgentResponse response);
}
