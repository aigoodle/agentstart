package io.aigoodle.runtime.agentscope.strategy;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.*;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Toolkit;
import io.aigoodle.agent.strategy.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import reactor.core.publisher.Flux;

/** The SDK owns function-call iteration and tool dispatch. */
public final class FunctionCallingChatExchange implements AgentFunctionCallingExecutor {
    public String exchange(AgentRunContext context, io.aigoodle.agent.api.AgentResponse response) {
        return exchange(context, new FunctionCallingToolCallbacks().create(context, response));
    }

    String exchange(AgentRunContext context, List<AgentTool> tools) {
        var toolkit = new Toolkit();
        tools.forEach(toolkit::registerAgentTool);
        var source = io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter.toSdk(
                context.getChatClient().model());
        Model model = new Model() {
            public String getModelName() {
                return source.getModelName();
            }

            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> schemas, GenerateOptions options) {
                return Flux.defer(() -> {
                    context.claimModelCall();
                    return source.stream(
                            messages,
                            schemas,
                            io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter.toSdk(
                                    AgentChatOptionsFactory.build(context.getDefinition())));
                });
            }
        };
        var messages = new ArrayList<Msg>();
        context.getHistory()
                .forEach(value -> messages.add(Msg.builder()
                        .role(MsgRole.valueOf(value.role().name()))
                        .textContent(value.content())
                        .build()));
        if (context.getFileContext() != null)
            messages.add(io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter.toSdk(context.getFileContext()));
        messages.add(
                Msg.builder().role(MsgRole.USER).textContent(context.getQuery()).build());
        var answer = new AtomicReference<String>();
        try (var agent = ReActAgent.builder()
                .name("agent")
                .sysPrompt(Objects.toString(context.getDefinition().getInstructions(), "You are a helpful assistant."))
                .model(model)
                .toolkit(toolkit)
                .maxIters(context.getDefinition().getMaxIterations())
                .journalEnabled(false)
                .build()) {
            agent.streamEvents(messages, RuntimeContext.builder().build())
                    .doOnNext(event -> {
                        context.checkActive();
                        if (event instanceof TextBlockDeltaEvent delta) context.publishToken(delta.getDelta());
                        if (event instanceof AgentResultEvent result)
                            answer.set(result.getResult().getTextContent());
                    })
                    .blockLast();
        }
        if (answer.get() == null) throw new IllegalStateException("AgentScope ended without an answer");
        return answer.get();
    }
}
