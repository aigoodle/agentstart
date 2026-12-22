package io.aigoodle.agent.service;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.common.exception.PlatformException;
import java.util.Map;

/** Optional integration for versioned input forms. The agent module has no dependency on workflow. */
public interface AgentInvocationSupport {
    record Bound(AgentDefinition definition, AgentRequest request) {}

    void validatePublication(AgentDefinition definition);

    Map<String, Object> config(AgentDefinition definition, String entry);

    Bound bind(AgentDefinition definition, AgentRequest request);

    static AgentInvocationSupport require(AgentInvocationSupport support) {
        if (support == null) throw new PlatformException(
                "invocation_unavailable", "当前服务未启用 Agent 调用参数校验", null);
        return support;
    }
}
