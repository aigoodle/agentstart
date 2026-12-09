package io.aigoodle.runtime.agentscope;

import static io.aigoodle.runtime.agentscope.NativeTestModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.*;
import io.aigoodle.common.context.*;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import reactor.core.publisher.Flux;

class AgentScopeStrategyMigrationTest {
    @ParameterizedTest
    @EnumSource(AgentStrategyType.class)
    void legacyNativeApplicationsUseSdkToolsAndPersistCanonicalRuntime(AgentStrategyType strategy) {
        var fixture = new Fixture();
        var definition = fixture.definition(strategy);
        var result = fixture.registry.run(definition, AgentRequest.of("compute"));
        assertEquals(AgentResponse.Status.COMPLETED, result.getStatus(), result.getError());
        assertEquals("answer 42", result.getText());
        assertEquals(1, fixture.toolCalls.get());
        int expectedCalls = strategy == AgentStrategyType.PLAN_EXECUTE ? 3 : 2;
        assertEquals(expectedCalls, fixture.modelCalls.get());
        assertEquals(expectedCalls, result.getUsage().modelCalls());
        assertEquals(expectedCalls * 12, result.getUsage().totalTokens());
        assertTrue(fixture.store
                .find("default", result.getRunId())
                .orElseThrow()
                .definitionJson()
                .contains("AGENTSCOPE"));
        assertEquals(
                strategy == AgentStrategyType.PLAN_EXECUTE,
                result.getSteps().stream().anyMatch(step -> step.getKind() == AgentStep.Kind.THOUGHT));
        verifyNoInteractions(fixture.retired);
    }

    @Test
    void planIsNotRegeneratedOrRechargedOnApprovalResume() {
        var fixture = new Fixture();
        var definition = fixture.definition(AgentStrategyType.PLAN_EXECUTE).toBuilder()
                .approvalRequiredTools(Set.of("echo"))
                .maxModelCalls(3)
                .build();
        var paused = fixture.registry.run(definition, AgentRequest.of("compute"));
        assertEquals(AgentResponse.Status.AWAITING_APPROVAL, paused.getStatus(), paused.getError());
        assertEquals(2, fixture.modelCalls.get());
        assertEquals(0, fixture.toolCalls.get());
        var complete = fixture.registry.resume(
                paused.getRunId(),
                new AgentResumeCommand(
                        paused.getPendingApproval().getApprovalId(), AgentResumeCommand.Decision.APPROVE));
        assertEquals(AgentResponse.Status.COMPLETED, complete.getStatus(), complete.getError());
        assertEquals(3, fixture.modelCalls.get());
        assertEquals(1, fixture.plans.get());
        assertEquals(1, fixture.toolCalls.get());
        assertEquals(36, complete.getUsage().totalTokens());
    }

    @Test
    void planningUsesTheSameModelBudgetAndStopsBeforeExecutingTools() {
        var fixture = new Fixture();
        var definition = fixture.definition(AgentStrategyType.PLAN_EXECUTE).toBuilder()
                .maxModelCalls(1)
                .build();
        var result = fixture.registry.run(definition, AgentRequest.of("compute"));
        assertEquals(AgentResponse.Status.FAILED, result.getStatus());
        assertTrue(result.getError().contains("budget exceeded"), result.getError());
        assertEquals(1, fixture.modelCalls.get());
        assertEquals(0, fixture.toolCalls.get());
        assertEquals(12, result.getUsage().totalTokens());
    }

    @Test
    void importsLegacyConversationOnlyOnceAndNeverForAnotherOwner() {
        var prompts = new ArrayList<List<Msg>>();
        Model model = new Model() {
            public String getModelName() {
                return "native";
            }

            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                prompts.add(List.copyOf(messages));
                return Flux.just(response(text("answer")));
            }
        };
        var models = mock(ModelService.class);
        when(models.getDefaultInstance("default", ModelType.LLM))
                .thenReturn(instance(
                        "native",
                        ModelEndpoint.builder()
                                .modelName("native")
                                .modelType(ModelType.LLM)
                                .build(),
                        model));
        var memory = mock(io.aigoodle.memory.MemoryManager.class);
        var oldQuestion = new io.aigoodle.memory.MemoryItem(
                "old",
                "default",
                "alice",
                "conversation",
                io.aigoodle.memory.MemoryTier.CONVERSATION,
                io.aigoodle.memory.MemoryRole.USER,
                "legacy question",
                .5,
                java.time.Instant.now(),
                null,
                0,
                Map.of());
        when(memory.history(eq("default"), eq("alice"), eq("conversation"), anyInt()))
                .thenReturn(List.of(oldQuestion));
        var factory = new DefaultAgentScopeAgentFactory(
                models,
                new ToolRegistry(List.of(), List.of()),
                SkillResolver.none(),
                new io.agentscope.core.state.InMemoryAgentStateStore(),
                null,
                memory);
        var runtime = new AgentScopeRuntime(Map.of("default", factory), () -> new InMemoryAgentRunStore(), memory);
        var definition =
                AgentDefinition.builder().id("legacy").memoryEnabled(true).build();
        var request = AgentRequest.builder()
                .query("next question")
                .conversationId("conversation")
                .build();
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId("default").userId("alice").build(), () -> {
                    assertTrue(runtime.run(definition, request).isCompleted());
                    assertTrue(runtime.run(definition, request).isCompleted());
                });
        assertEquals(
                1,
                prompts.getLast().stream()
                        .filter(message -> "legacy question".equals(message.getTextContent()))
                        .count());
        verify(memory, times(1)).history(eq("default"), eq("alice"), eq("conversation"), anyInt());
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId("default").userId("bob").build(),
                () -> assertTrue(runtime.run(definition, request).isCompleted()));
        assertFalse(prompts.getLast().stream().anyMatch(message -> "legacy question".equals(message.getTextContent())));
    }

    private static final class Fixture {
        final AtomicInteger modelCalls = new AtomicInteger();
        final AtomicInteger toolCalls = new AtomicInteger();
        final AtomicInteger plans = new AtomicInteger();
        final InMemoryAgentRunStore store = new InMemoryAgentRunStore();
        final AgentRuntime retired = mock(AgentRuntime.class);
        final AgentRuntimeRegistry registry;

        Fixture() {
            Model model = new Model() {
                public String getModelName() {
                    return "native-script";
                }

                public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                    modelCalls.incrementAndGet();
                    ContentBlock output;
                    if (messages.getLast().getTextContent().startsWith("Before executing")) {
                        assertTrue(tools.isEmpty());
                        plans.incrementAndGet();
                        output = text("[\"Compute using echo\",\"Answer from the result\"]");
                    } else {
                        boolean finished = messages.stream()
                                .flatMap(message -> message.getContent().stream())
                                .anyMatch(ToolResultBlock.class::isInstance);
                        output = finished ? text("answer 42") : tool("call-1", "echo", "{\"value\":42}");
                    }
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(output))
                            .usage(ChatUsage.builder()
                                    .inputTokens(10)
                                    .outputTokens(2)
                                    .build())
                            .build());
                }
            };
            var models = mock(ModelService.class);
            when(models.getDefaultInstance("default", ModelType.LLM))
                    .thenReturn(instance(
                            "native-script",
                            ModelEndpoint.builder()
                                    .modelName("native-script")
                                    .modelType(ModelType.LLM)
                                    .build(),
                            model));
            ToolDefinition echo = new ToolDefinition() {
                public String name() {
                    return "echo";
                }

                public String description() {
                    return "Echo a number";
                }

                public String inputSchema() {
                    return "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"integer\"}},\"required\":[\"value\"]}";
                }

                public Object execute(Map<String, Object> input) {
                    toolCalls.incrementAndGet();
                    return input.get("value");
                }
            };
            var factory = new DefaultAgentScopeAgentFactory(
                    models, new ToolRegistry(List.of(echo), List.of()), SkillResolver.none());
            var runtime = new AgentScopeRuntime(Map.of("default", factory), () -> store);
            registry = new AgentRuntimeRegistry(retired, List.of(runtime));
        }

        AgentDefinition definition(AgentStrategyType strategy) {
            return AgentDefinition.builder()
                    .id("legacy")
                    .name("legacy")
                    .runtimeType("NATIVE")
                    .strategy(strategy)
                    .toolNames(List.of("echo"))
                    .memoryEnabled(false)
                    .maxIterations(4)
                    .build();
        }
    }
}
