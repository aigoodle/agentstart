package io.aigoodle.runtime.agentscope;

import static io.aigoodle.runtime.agentscope.NativeTestModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.aigoodle.agent.api.*;
import io.aigoodle.common.context.*;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.telemetry.api.ObservationTracer;
import io.aigoodle.tool.ToolRegistry;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

class AgentScopeHarnessMemoryTest {
    @TempDir
    Path workspace;

    @Test
    void sdkMemorySurvivesNewAgentAndSessionButNeverCrossesCallerIdentity() throws Exception {
        var saved = new AtomicBoolean();
        var recallPrompts = new ArrayList<String>();
        Model model = new Model() {
            public String getModelName() {
                return "offline";
            }

            public Flux<ChatResponse> stream(List<Msg> prompt, List<ToolSchema> tools, GenerateOptions options) {
                boolean recall = prompt.stream().anyMatch(m -> "recall-color".equals(m.getTextContent()));
                if (recall)
                    recallPrompts.add(prompt.stream()
                            .map(Msg::getTextContent)
                            .collect(java.util.stream.Collectors.joining("\n")));
                var answer = saved.compareAndSet(false, true)
                        ? tool("remember", "memory_save", "{\"content\":\"- [user] Favorite color is blue.\"}")
                        : text("- [user] Favorite color is blue.");
                return Flux.just(response(answer));
            }
        };
        var models = mock(ModelService.class);
        when(models.getDefaultInstance("tenant", ModelType.LLM))
                .thenReturn(instance(
                        "fake",
                        ModelEndpoint.builder()
                                .modelName("fake")
                                .modelType(ModelType.LLM)
                                .build(),
                        model));
        var state = new io.agentscope.core.state.InMemoryAgentStateStore();
        var factory = new DefaultAgentScopeAgentFactory(
                models, new ToolRegistry(List.of(), List.of()), SkillResolver.none(), state);
        factory.configure(null, null, ObservationTracer.NOOP, workspace, true, 24000);
        var definition = AgentDefinition.builder()
                .id("assistant")
                .tenantId("tenant")
                .name("assistant")
                .runtimeType("AGENTSCOPE")
                .toolSelectionConfigured(true)
                .maxToolCalls(3)
                .maxModelCalls(12)
                .build();
        var owner = CurrentUser.builder().tenantId("tenant").userId("alice").build();
        var response = UserContextHolder.callAs(owner, () -> new AgentScopeRuntime(Map.of("default", factory))
                .run(
                        definition,
                        AgentRequest.builder()
                                .query("remember-color")
                                .conversationId("one")
                                .build()));
        assertEquals(AgentResponse.Status.COMPLETED, response.getStatus(), response.getError());
        assertTrue(response.getSteps().stream().anyMatch(step -> "memory_save".equals(step.getAction())));
        try (var files = java.nio.file.Files.walk(workspace)) {
            assertTrue(files.filter(f -> f.getFileName().toString().equals("MEMORY.md"))
                    .anyMatch(f -> {
                        try {
                            return java.nio.file.Files.readString(f).contains("blue");
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }));
        }
        var reader = new AgentScopeMemoryReader(workspace);
        var notes = reader.read("tenant", "alice", List.of("assistant"));
        assertFalse(notes.incomplete());
        assertTrue(notes.documents().stream()
                .anyMatch(doc -> doc.name().equals("MEMORY.md") && doc.content().contains("blue")));
        assertTrue(
                reader.read("tenant", "bob", List.of("assistant")).documents().isEmpty());
        assertTrue(
                reader.read("other", "alice", List.of("assistant")).documents().isEmpty());
        assertTrue(reader.read("tenant", "alice", List.of("other")).documents().isEmpty());
        UserContextHolder.runAs(owner, () -> new AgentScopeRuntime(Map.of("default", factory))
                .run(
                        definition,
                        AgentRequest.builder()
                                .query("recall-color")
                                .conversationId("two")
                                .build()));
        assertTrue(recallPrompts.getFirst().contains("Favorite color is blue"));
        recallPrompts.clear();
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId("tenant").userId("bob").build(),
                () -> new AgentScopeRuntime(Map.of("default", factory))
                        .run(
                                definition,
                                AgentRequest.builder()
                                        .query("recall-color")
                                        .conversationId("three")
                                        .build()));
        assertFalse(recallPrompts.getFirst().contains("Favorite color is blue"));
        factory.forgetPersonalState("tenant", "alice", "one");
        recallPrompts.clear();
        UserContextHolder.runAs(owner, () -> new AgentScopeRuntime(Map.of("default", factory))
                .run(
                        definition,
                        AgentRequest.builder()
                                .query("recall-color")
                                .conversationId("fresh")
                                .build()));
        assertFalse(recallPrompts.getFirst().contains("Favorite color is blue"));
    }
}
