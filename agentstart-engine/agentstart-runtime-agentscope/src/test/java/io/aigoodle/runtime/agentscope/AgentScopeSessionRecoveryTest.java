package io.aigoodle.runtime.agentscope;

import static io.aigoodle.runtime.agentscope.NativeTestModels.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.*;
import io.agentscope.core.message.*;
import io.agentscope.core.model.*;
import io.agentscope.core.state.InMemoryAgentStateStore;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class AgentScopeSessionRecoveryTest {
    private final InMemoryAgentStateStore store = new InMemoryAgentStateStore();
    private final RuntimeContext context =
            RuntimeContext.builder().userId("owner").sessionId("conversation").build();
    private final AtomicInteger modelCalls = new AtomicInteger();

    private ReActAgent agent() {
        return ReActAgent.builder()
                .name("assistant")
                .journalEnabled(false)
                .stateStore(store)
                .model(new Model() {
                    public String getModelName() {
                        return "offline";
                    }

                    public Flux<ChatResponse> stream(
                            List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                        modelCalls.incrementAndGet();
                        assertTrue(io.aigoodle.common.util.JsonUtils.toJson(messages)
                                .contains("managed-image"));
                        return Flux.just(response(text("Existing image ready")));
                    }
                })
                .build();
    }

    private void seed(String... names) {
        try (var agent = agent()) {
            agent.updateAgentState(context, "test.pending", state -> {
                state.contextMutable()
                        .add(Msg.builder()
                                .role(MsgRole.ASSISTANT)
                                .name("assistant")
                                .content(List.of(tool("generated", "generate", "{}")))
                                .build());
                state.contextMutable()
                        .add(Msg.builder()
                                .role(MsgRole.TOOL)
                                .name("assistant")
                                .content(List.of(ToolResultBlock.text("managed-image: READY")
                                        .withIdAndName("generated", "generate")))
                                .build());
                var calls = new ArrayList<ContentBlock>();
                for (String name : names)
                    calls.add(ToolUseBlock.builder()
                            .id(name + "-call")
                            .name(name)
                            .input(Map.of())
                            .state(ToolCallState.ASKING)
                            .build());
                state.contextMutable()
                        .add(Msg.builder()
                                .role(MsgRole.ASSISTANT)
                                .name("assistant")
                                .content(calls)
                                .build());
            });
        }
    }

    @Test
    void persistedObsoleteWaitAndOptionalMemoryAreResolvedOnceWithoutLosingTheImage() {
        seed("wait_async_results", "memory_save");
        try (var execution = new AgentScopeExecution(agent(), Set.of("wait_async_results", "memory_save"))) {
            var events = execution.stream("Show my image", null, context)
                    .collectList()
                    .block();
            assertTrue(events.stream().noneMatch(RequireUserConfirmEvent.class::isInstance));
            assertEquals(1, modelCalls.get());
            assertTrue(AgentScopeSessionRecovery.pending(execution.delegate(), context)
                    .isEmpty());
        }
        try (var execution = new AgentScopeExecution(agent(), Set.of("wait_async_results", "memory_save"))) {
            var before =
                    execution.delegate().getAgentState(context).getContext().size();
            AgentScopeSessionRecovery.recover(
                    execution.delegate(), context, Set.of("wait_async_results", "memory_save"), null);
            assertEquals(
                    before,
                    execution.delegate().getAgentState(context).getContext().size());
        }
    }

    @Test
    void pendingBusinessApprovalIsReturnedAsAnEventInsteadOfAnSdkFailure() {
        seed("wait_async_results", "send_payment");
        try (var execution = new AgentScopeExecution(agent(), Set.of("wait_async_results"))) {
            var events =
                    execution.stream("Continue", null, context).collectList().block();
            var asking = (RequireUserConfirmEvent) events.getFirst();
            assertEquals(
                    List.of("send_payment"),
                    asking.getToolCalls().stream().map(ToolUseBlock::getName).toList());
            assertEquals(0, modelCalls.get());
        }
    }

    @Test
    void explicitlyRequiredMemoryApprovalIsPreserved() {
        seed("memory_save");
        try (var execution = new AgentScopeExecution(agent(), Set.of("wait_async_results"))) {
            var events =
                    execution.stream("Continue", null, context).collectList().block();
            assertInstanceOf(RequireUserConfirmEvent.class, events.getFirst());
            assertEquals(0, modelCalls.get());
        }
    }

    @Test
    void oldConfirmationCannotExecuteARetiredCall() {
        seed("wait_async_results");
        try (var execution = new AgentScopeExecution(agent(), Set.of("wait_async_results"))) {
            var call = AgentScopeSessionRecovery.pending(execution.delegate(), context)
                    .getFirst();
            var confirmation = Msg.builder()
                    .role(MsgRole.USER)
                    .content(List.of(text("")))
                    .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, List.of(new ConfirmResult(true, call))))
                    .build();
            var events =
                    execution.stream("", confirmation, context).collectList().block();
            assertTrue(events.stream().noneMatch(RequireUserConfirmEvent.class::isInstance));
            assertEquals(1, modelCalls.get());
        }
    }
}
