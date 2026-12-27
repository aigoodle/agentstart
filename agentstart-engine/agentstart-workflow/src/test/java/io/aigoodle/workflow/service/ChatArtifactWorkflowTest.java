package io.aigoodle.workflow.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.ChatArtifactTurn;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.TextBlock;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.a2a.A2aClient;
import io.aigoodle.workflow.chat.ChatFluxHandle;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeInputCapture;
import io.aigoodle.workflow.node.builtin.AgentHandoff;
import io.aigoodle.workflow.node.builtin.AgentNodeExecutor;
import io.aigoodle.workflow.node.builtin.LlmNodeExecutor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

class ChatArtifactWorkflowTest {
    private final ChatArtifactTurn turn = mock(ChatArtifactTurn.class, CALLS_REAL_METHODS);

    @Test
    void injectsOnlyIntoTheReplyModelAndKeepsFileContentOutOfWorkflowState() {
        var model = mock(ChatModel.class);
        var models = mock(ModelService.class);
        when(models.getChatModel(anyString(), eq("model"))).thenReturn(model);
        when(turn.instructions()).thenReturn("format rule");
        when(turn.context(false)).thenReturn("private material");
        when(model.stream(anyList(), anyList(), nullable(ChatOptions.class))).thenAnswer(call -> {
            List<ChatMessage> messages = call.getArgument(0);
            assertEquals(List.of(MessageRole.SYSTEM, MessageRole.USER, MessageRole.USER),
                    messages.stream().map(ChatMessage::getRole).toList());
            assertEquals(List.of("original\n\nformat rule", "private material", "question"),
                    messages.stream().map(ChatMessage::getTextContent).toList());
            assertEquals(true, messages.get(1).getMetadata().get("transientFileContext"));
            return Flux.just(ChatResponse.builder()
                    .content(List.of(TextBlock.builder().text("raw answer").build())).build());
        });
        var reply = NodeDef.of("reply", NodeType.LLM)
                .with("modelId", "model").with("systemPrompt", "original")
                .with("userPrompt", "{{#sys.query#}}").with("memoryEnabled", false);
        var graph = new WorkflowGraph()
                .addNode(NodeDef.of("other", NodeType.LLM))
                .addNode(reply)
                .addNode(NodeDef.of("answer", NodeType.ANSWER).with("answer", "Reply {{#reply.text#}}"));
        WorkflowChatBinding.apply(graph, null, turn);
        assertNull(graph.node("other").getChatArtifactTurn());
        assertSame(turn, reply.getChatArtifactTurn());
        assertFalse(JsonUtils.toJson(graph).contains("chatArtifactTurn"));
        var context = ExecutionContext.start(Map.of("query", "question"), "chat", new ChatStreamSink(token -> {}));
        context.setTenantId("tenant");
        var inputs = new AtomicReference<Map<String, Object>>();
        try (var ignored = NodeInputCapture.open(inputs::set)) {
            var result = new LlmNodeExecutor(models).execute(reply, context);
            assertEquals("raw answer", ((ChatFluxHandle) result.getOutputs().get("text")).getFutureMessage());
        }
        assertFalse(JsonUtils.toJson(inputs.get()).contains("private material"));
        verify(turn).disableRecall();
        verify(turn).context(false);
        verify(turn, never()).project(any());
    }

    @Test
    void endSelectorBindsOnlyTheReplyAgentWithoutExposingTheHookAsAVariable() {
        var graph = new WorkflowGraph()
                .addNode(NodeDef.of("other", NodeType.LLM))
                .addNode(NodeDef.of("reply", NodeType.AGENT))
                .addNode(NodeDef.of("end", NodeType.END)
                        .with("outputs", Map.of("debug", "{{#other.text#}}"))
                        .with("output", List.of(Map.of("name", "answer", "variableSelector", List.of("reply", "text")))));
        WorkflowChatBinding.apply(graph, null, turn);
        var runtime = mock(AgentRuntime.class);
        when(runtime.run(any(), any())).thenReturn(new AgentResponse().complete("done"));
        var context = ExecutionContext.start(Map.of("query", "question"), null, null);
        assertFalse(new AgentNodeExecutor(runtime).execute(graph.node("reply"), context).isFailed());
        var captured = ArgumentCaptor.forClass(AgentRequest.class);
        verify(runtime).run(any(), captured.capture());
        var request = captured.getValue();
        assertSame(turn, request.getChatArtifactTurn());
        assertEquals("question", request.getQuery());
        assertFalse(request.getVariables().containsValue(turn));
        assertFalse(JsonUtils.toJson(request).contains("chatArtifactTurn"));
    }

    @Test
    void absentInstructionsAndEmptyContextDoNotChangeThePrompt() {
        var model = mock(ChatModel.class);
        var models = mock(ModelService.class);
        when(models.getChatModel(anyString(), eq("model"))).thenReturn(model);
        when(turn.context(true)).thenReturn("  ");
        when(model.stream(anyList(), anyList(), nullable(ChatOptions.class))).thenAnswer(call -> {
            List<ChatMessage> messages = call.getArgument(0);
            assertEquals(List.of("question"), messages.stream().map(ChatMessage::getTextContent).toList());
            return Flux.empty();
        });
        var reply = NodeDef.of("reply", NodeType.LLM)
                .with("modelId", "model").with("userPrompt", "question")
                .with("memory", Map.of("window", Map.of("enabled", true)));
        WorkflowChatBinding.apply(new WorkflowGraph().addNode(reply), null, turn);
        var context = ExecutionContext.start(Map.of(), "chat", new ChatStreamSink(token -> {}));
        context.setTenantId("tenant");
        assertFalse(new LlmNodeExecutor(models).execute(reply, context).isFailed());
        verify(turn).context(true);
        verify(turn, never()).disableRecall();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void autoRouteDeliversTheHookOnlyToASelectedLocalAgent(boolean local) {
        var node = NodeDef.of("reply", NodeType.AGENT)
                .with("agentSource", "AUTO")
                .with("candidates", List.of(
                        Map.of("appId", "local", "versionId", "v1", "description", "one"),
                        Map.of("peerId", "remote", "description", "two")));
        WorkflowChatBinding.apply(new WorkflowGraph().addNode(node), null, turn);
        var versions = mock(AgentVersionService.class);
        when(versions.definition("tenant", "local", "v1"))
                .thenReturn(AgentDefinition.builder().id("local").tenantId("tenant").build());
        var remote = mock(A2aClient.class);
        when(remote.send(eq("tenant"), eq("remote"), anyString(), eq("question"), anyLong()))
                .thenReturn(new A2aClient.Reply("remote reply", "task", "context"));
        AgentRuntime runtime = (agent, request, steps, tokens) -> {
            assertEquals("question", request.getQuery());
            if ("workflow-router".equals(agent.getName())) {
                assertNull(request.getChatArtifactTurn());
                return new AgentResponse().complete(local ? "1" : "2");
            }
            assertEquals("local", agent.getId());
            assertSame(turn, request.getChatArtifactTurn());
            return new AgentResponse().complete("local reply");
        };
        var executor = new AgentNodeExecutor(runtime, null, new AgentHandoff(runtime, () -> versions, remote));
        var context = ExecutionContext.start(Map.of("query", "question"), null, null);
        context.setTenantId("tenant");
        var result = executor.execute(node, context);
        assertFalse(result.isFailed(), result.getError());
        assertEquals(local ? "local reply" : "remote reply", result.getOutputs().get("text"));
        if (!local) verify(turn).disableRecall();
        verify(turn, never()).context(anyBoolean());
    }

    @Test
    void skipsAmbiguousModelsButLeavesProjectionAvailableForTheFinalReply() {
        var graph = new WorkflowGraph()
                .addNode(NodeDef.of("a", NodeType.LLM))
                .addNode(NodeDef.of("b", NodeType.AGENT))
                .addNode(NodeDef.of("answer", NodeType.ANSWER).with("answer", "{{#a.text#}} {{#b.text#}}"));
        WorkflowChatBinding.apply(graph, null, turn);
        assertTrue(graph.getNodes().stream().allMatch(node -> node.getChatArtifactTurn() == null));
        verify(turn).disableRecall();
        verify(turn, never()).disableProjection();
    }

    @ParameterizedTest
    @ValueSource(strings = {"json_object", "json_schema"})
    void responseFormatCannotBeOverriddenByFileInstructions(String format) {
        var reply = NodeDef.of("reply", NodeType.LLM).with("responseFormat", format);
        WorkflowChatBinding.apply(new WorkflowGraph().addNode(reply), null, turn);
        assertNull(reply.getChatArtifactTurn());
        verify(turn).disableProjection();
    }

    @Test
    void structuredReplyDisablesProjectionAndNeverLeaksMaterialToAnIntermediateModel() {
        var graph = new WorkflowGraph()
                .addNode(NodeDef.of("other", NodeType.LLM))
                .addNode(NodeDef.of("reply", NodeType.LLM).with("structOutput", Map.of("enabled", true)))
                .addNode(NodeDef.of("answer", NodeType.ANSWER).with("answer", "{{#reply.struct.name#}}"));
        WorkflowChatBinding.apply(graph, null, turn);
        assertTrue(graph.getNodes().stream().allMatch(node -> node.getChatArtifactTurn() == null));
        verify(turn).disableProjection();
    }
}
