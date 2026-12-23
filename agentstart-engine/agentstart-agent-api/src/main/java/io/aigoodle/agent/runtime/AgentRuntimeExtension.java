package io.aigoodle.agent.runtime;

/** 按唯一类型注册的执行后端。宿主按类型路由，扩展负责保存可恢复的运行时标识。 */
public interface AgentRuntimeExtension extends AgentRuntime {
    String runtimeType();

    default AgentRuntimeCapabilities capabilities() {
        return AgentRuntimeCapabilities.NONE;
    }
}
