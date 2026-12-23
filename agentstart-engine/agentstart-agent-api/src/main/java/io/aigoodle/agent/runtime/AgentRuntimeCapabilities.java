package io.aigoodle.agent.runtime;

import io.aigoodle.agent.api.AgentStrategyType;
import java.util.List;

/**
 * 运行时主动声明可用能力，供编辑器和接入层查询。未声明的扩展默认关闭可选能力。
 * synchronousExport 表示支持无委派、无审批、禁用记忆的同步调用，实际导出仍由宿主逐项授权。
 */
public record AgentRuntimeCapabilities(
        List<AgentStrategyType> strategies,
        boolean approvals,
        boolean structuredOutput,
        boolean memory,
        boolean synchronousExport) {
    public static final AgentRuntimeCapabilities NONE =
            new AgentRuntimeCapabilities(List.of(), false, false, false, false);

    public AgentRuntimeCapabilities {
        strategies = List.copyOf(strategies);
    }
}
