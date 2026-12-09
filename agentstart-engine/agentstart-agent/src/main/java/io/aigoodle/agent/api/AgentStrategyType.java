package io.aigoodle.agent.api;

/** The reasoning strategy an agent uses. */
public enum AgentStrategyType {

    /** AgentScope reasoning and governed tool execution. */
    REACT,

    /** Native tool calling delegated to AgentScope. */
    FUNCTION_CALLING,

    /** Plan the work, execute each step, and synthesize a final response. */
    PLAN_EXECUTE
}
