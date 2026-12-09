package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentToolSelectorTest {

    private final ToolDefinition search = tool("search");
    private final ToolDefinition calculator = tool("calculator");

    @Test
    void noAllowlistMakesEveryRegisteredToolAvailable() {
        AgentToolSelector selector = new AgentToolSelector(List.of(search, calculator));

        assertThat(selector.selectFor(agentNode())).containsExactly(search, calculator);
    }

    @Test
    void selectsToolsInRegistrationOrderUsingNormalizedNames() {
        AgentToolSelector selector = new AgentToolSelector(List.of(search, calculator));
        NodeDef node = agentNode().with("tools", List.of(" calculator ", "missing", "calculator"));

        assertThat(selector.selectFor(node)).containsExactly(calculator);
    }

    @Test
    void blankAllowlistEntriesPreserveDefaultAllToolsBehavior() {
        AgentToolSelector selector = new AgentToolSelector(List.of(search, calculator));
        NodeDef node = agentNode().with("tools", List.of(" ", ""));

        assertThat(selector.selectFor(node)).containsExactly(search, calculator);
    }

    @Test
    void unreadableToolMetadataIsSkippedWithoutBreakingOtherTools() {
        ToolDefinition brokenTool = mock(ToolDefinition.class);
        when(brokenTool.name()).thenThrow(new IllegalStateException("definition unavailable"));
        AgentToolSelector selector = new AgentToolSelector(List.of(brokenTool, calculator));
        NodeDef node = agentNode().with("tools", List.of("calculator"));

        assertThat(selector.selectFor(node)).containsExactly(calculator);
    }

    private static ToolDefinition tool(String name) {
        ToolDefinition callback = mock(ToolDefinition.class);
        when(callback.name()).thenReturn(name);
        return callback;
    }

    private static NodeDef agentNode() {
        return NodeDef.of("agent", NodeType.AGENT);
    }
}
