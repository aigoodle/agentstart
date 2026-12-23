package io.aigoodle.agent.api;

/** The reasoning strategy an agent uses. */
public enum AgentStrategyType {

    /** 交替执行推理和受控工具调用。 */
    REACT,

    /** 使用模型的原生工具调用能力。 */
    FUNCTION_CALLING,

    /** Plan the work, execute each step, and synthesize a final response. */
    PLAN_EXECUTE
}
