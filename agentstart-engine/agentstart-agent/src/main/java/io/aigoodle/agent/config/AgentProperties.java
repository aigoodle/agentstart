package io.aigoodle.agent.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Agent runtime configuration ({@code spring-agent.agent.*}).
 */
@ConfigurationProperties(prefix = "spring-agent.agent")
public class AgentProperties {
    /** 新请求的默认运行时类型，对应 AgentRuntimeExtension.runtimeType()。 */
    private String defaultRuntime = io.aigoodle.agent.runtime.AgentRuntimeRegistry.AGENTSCOPE;

    private int maxContextCharacters = 32_000;
    private double longTermContextShare = 0.25;
    private int contextSummaryCharacters = 1_000;

    public String getDefaultRuntime() {
        return defaultRuntime;
    }

    public void setDefaultRuntime(String defaultRuntime) {
        this.defaultRuntime = io.aigoodle.agent.runtime.AgentRuntimeRegistry.normalizeDefault(defaultRuntime);
    }

    public int getMaxContextCharacters() {
        return maxContextCharacters;
    }

    public void setMaxContextCharacters(int value) {
        maxContextCharacters = value;
    }

    public double getLongTermContextShare() {
        return longTermContextShare;
    }

    public void setLongTermContextShare(double value) {
        longTermContextShare = value;
    }

    public int getContextSummaryCharacters() {
        return contextSummaryCharacters;
    }

    public void setContextSummaryCharacters(int value) {
        contextSummaryCharacters = value;
    }
}
