package io.aigoodle.agent.api;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.agent.runtime.AgentRuntime;
import org.junit.jupiter.api.Test;

class AgentApiTest {
    @Test
    void standaloneRuntimeNeedsOnlyPlatformContracts() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.agentscope.core.agent.ReActAgent"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.aigoodle.agent.service.AgentService"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.aigoodle.tool.ToolRegistry"));
        assertThrows(
                ClassNotFoundException.class, () -> Class.forName("com.baomidou.mybatisplus.core.mapper.BaseMapper"));
        AgentRuntime runtime = (definition, request, steps, tokens) -> {
            tokens.accept(request.getQuery());
            return AgentResponse.forConversation(request.getConversationId()).complete("完成");
        };
        var streamed = new StringBuilder();
        var response = runtime.run(AgentDefinition.builder().build(), AgentRequest.of("你好"), null, streamed::append);
        assertEquals("你好", streamed.toString());
        assertEquals("完成", response.getText());
    }
}
