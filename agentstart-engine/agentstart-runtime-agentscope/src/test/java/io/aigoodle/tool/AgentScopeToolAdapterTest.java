package io.aigoodle.tool;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.aigoodle.runtime.agentscope.AgentScopeToolsAutoConfiguration;
import io.aigoodle.tool.adapter.AgentScopeToolAdapter;
import io.aigoodle.tool.builtin.CalculatorTool;
import io.aigoodle.tool.execution.ToolExecutionContext;
import io.aigoodle.tool.execution.ToolExecutionContextProvider;
import io.aigoodle.tool.execution.ToolExecutionGateway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AgentScopeToolAdapterTest {
    @Test
    void nativeCallbacksHonorPrimaryGatewayAndIdentity() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentScopeToolsAutoConfiguration.class))
                .withBean("calculator", CalculatorTool.class, CalculatorTool::new)
                .withBean("fallback", ToolExecutionGateway.class, ToolExecutionGateway::direct)
                .withBean(
                        "policy",
                        ToolExecutionGateway.class,
                        () -> (tool, args, identity) -> identity.tenantId(),
                        bean -> bean.setPrimary(true))
                .withBean("guest", ToolExecutionContextProvider.class, ToolExecutionContextProvider::anonymous)
                .withBean(
                        "trusted",
                        ToolExecutionContextProvider.class,
                        () -> () -> new ToolExecutionContext("run", "trusted-tenant", "user", null, java.util.Map.of()),
                        bean -> bean.setPrimary(true))
                .run(context -> assertEquals(
                        "trusted-tenant",
                        call(context.getBean("calculatorAgentTool", AgentTool.class), "{\"expression\":\"6*7\"}")));
    }

    @Test
    void callbackAdapterParsesJsonAndReturnsString() {
        AgentTool cb = new AgentScopeToolAdapter(new CalculatorTool());
        assertEquals("calculator", cb.getName());
        assertNotNull(cb.getParameters());
        // The native adapter retains the tool schema and governed invocation.
        assertEquals("42", call(cb, "{\"expression\":\"6*7\"}"));
    }

    private static String call(AgentTool tool, String input) {
        var use = ToolUseBlock.builder()
                .id("call")
                .name(tool.getName())
                .input(io.aigoodle.common.util.JsonUtils.parseMap(input))
                .build();
        var result = tool.callAsync(ToolCallParam.builder()
                        .toolUseBlock(use)
                        .input(use.getInput())
                        .build())
                .block();
        return ((TextBlock) result.getOutput().getFirst()).getText();
    }
}
