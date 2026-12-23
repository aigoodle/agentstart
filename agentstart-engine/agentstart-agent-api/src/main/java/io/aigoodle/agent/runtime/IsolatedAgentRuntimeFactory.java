package io.aigoodle.agent.runtime;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.tool.ToolDefinition;
import java.util.List;

/**
 * 隔离执行 SPI。每次调用只允许使用本次明确提供的工具和只读历史。
 * 实现须创建独立状态，禁止回退到生产会话、工作区或全局工具注册表。
 */
public interface IsolatedAgentRuntimeFactory {
    /** 写入评测快照的稳定标识，避免更换后端后使用不同协议重放。 */
    String runtimeId();

    boolean supports(AgentDefinition definition);

    AgentRuntime create(List<ToolDefinition> tools, MemoryManager history);
}
