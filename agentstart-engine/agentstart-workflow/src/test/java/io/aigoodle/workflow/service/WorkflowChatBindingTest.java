package io.aigoodle.workflow.service;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.agent.api.AgentMessage;
import io.aigoodle.agent.api.ChatOverrides;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkflowChatBindingTest {
    private final ChatOverrides options =
            new ChatOverrides(List.of(AgentMessage.user("previous")), 0.2, null, null, null, null, null);

    @Test
    void rejectsMissingAndAmbiguousTargetsOnlyWhenOverridesAreRequested() {
        var graph = new WorkflowGraph()
                .addNode(NodeDef.of("structured", NodeType.LLM).with("structOutputEnabled", true))
                .addNode(NodeDef.of("remote", NodeType.AGENT).with("agentSource", "A2A"))
                .addNode(NodeDef.of("classifier", NodeType.QUESTION_CLASSIFIER));
        WorkflowChatBinding.apply(graph, null);
        var failure = assertThrows(PlatformException.class, () -> WorkflowChatBinding.apply(graph, options));
        assertEquals("invalid_parameter", failure.getCode());
        graph.addNode(NodeDef.of("a", NodeType.AGENT)).addNode(NodeDef.of("b", NodeType.LLM));
        assertThrows(PlatformException.class, () -> WorkflowChatBinding.apply(graph, options));
        assertTrue(graph.getNodes().stream().noneMatch(node -> node.getChatOverrides() != null));
    }

    @Test
    void bindsOnlyTheTextAgentAndRetainsOverridesInCheckpointButNeverInPublishedConfig() {
        var graph = new WorkflowGraph()
                .addNode(NodeDef.of("structured", NodeType.LLM).with("structOutputEnabled", true))
                .addNode(NodeDef.of("answer", NodeType.AGENT).with("agentSource", "PUBLISHED"));
        WorkflowChatBinding.apply(graph, options);
        assertNull(graph.node("structured").getChatOverrides());
        assertFalse(graph.node("answer").getData().containsKey("chatOverrides"));
        var restored = JsonUtils.parse(JsonUtils.toJson(graph), WorkflowGraph.class);
        assertEquals(options, restored.node("answer").getChatOverrides());
        var codec = new WorkflowGraphCodec();
        assertNull(codec.read(codec.write(graph)).node("answer").getChatOverrides());
    }
}
