package io.aigoodle.runtime.agentscope;

import static io.aigoodle.runtime.agentscope.NativeTestModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.*;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.ChatArtifactTurn;
import io.aigoodle.agent.runtime.InMemoryAgentRunStore;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;

class ChatArtifactAgentScopeTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nextSdkTurnSeesOnlyTheOriginalQueryAndProjectedAssistantReply(
            boolean harness, @TempDir java.nio.file.Path workspace) {
        var turns = new ArrayList<List<Msg>>();
        Model model = new Model() {
            public String getModelName() {
                return "offline";
            }

            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                turns.add(List.copyOf(messages));
                return Flux.just(response(text(turns.size() == 1 ? "raw" : "done")));
            }
        };
        var models = mock(ModelService.class);
        when(models.getDefaultInstance("default", ModelType.LLM)).thenReturn(instance(
                "offline", ModelEndpoint.builder().modelName("offline").modelType(ModelType.LLM).build(), model));
        var factory = new DefaultAgentScopeAgentFactory(
                models, new ToolRegistry(List.of(), List.of()), SkillResolver.none());
        if (harness) factory.configure(null, null, null, workspace, true, 24000);
        var memory = mock(MemoryManager.class);
        var store = new InMemoryAgentRunStore();
        var runtime = new AgentScopeRuntime(Map.of("default", factory), () -> store, memory);
        var definition = AgentDefinition.builder()
                .id("test").instructions("app rule").memoryEnabled(true).build();
        var turn = mock(ChatArtifactTurn.class, CALLS_REAL_METHODS);
        when(turn.instructions()).thenReturn("format rule");
        when(turn.context(true)).thenReturn("private material");
        when(turn.project("raw")).thenReturn("card");
        var caller = CurrentUser.builder().tenantId("default").userId("alice").build();
        UserContextHolder.runAs(caller, () -> {
            var request = AgentRequest.builder().conversationId("same").query("question").build();
            var first = runtime.run(definition, request.toBuilder().chatArtifactTurn(turn).build());
            assertEquals("raw", first.getText(), first.getError());
            var second = runtime.run(definition, request.toBuilder().query("follow").build());
            assertEquals("done", second.getText(), second.getError());
        });
        var first = turns.getFirst();
        assertEquals(MsgRole.SYSTEM, first.getFirst().getRole());
        assertTrue(first.getFirst().getTextContent().contains("app rule"));
        assertTrue(first.getFirst().getTextContent().contains("format rule"));
        assertEquals(MsgRole.USER, first.get(first.size() - 2).getRole());
        assertEquals("private material", first.get(first.size() - 2).getTextContent());
        assertEquals("question", first.getLast().getTextContent());
        var follow = turns.stream().filter(turnMessages -> "follow".equals(turnMessages.getLast().getTextContent()))
                .findFirst().orElseThrow();
        assertEquals(List.of("question", "card", "follow"),
                follow.stream().filter(m -> m.getRole() != MsgRole.SYSTEM).map(Msg::getTextContent).toList());
        assertFalse(follow.getFirst().getTextContent().contains("format rule"));
        assertFalse(turns.stream().skip(1).flatMap(List::stream)
                .anyMatch(m -> m.getTextContent().contains("private material")));
        if (harness)
            verify(memory).rememberTranscript(eq("default"), any(), eq("same"), eq("question"), eq("card"), eq("test"));
        else
            verify(memory).rememberExchange(eq("default"), any(), eq("same"), eq("question"), eq("card"), eq("test"));
        verify(turn, never()).disableRecall();
    }
}
