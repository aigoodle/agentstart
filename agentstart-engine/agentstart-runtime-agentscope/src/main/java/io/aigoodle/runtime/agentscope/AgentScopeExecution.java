package io.aigoodle.runtime.agentscope;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.UserMessage;
import io.agentscope.harness.agent.HarnessAgent;
import io.aigoodle.agent.api.AgentMessage;
import java.util.ArrayList;
import java.util.List;
import reactor.core.publisher.Flux;

/** Owns either core or Harness resources without exposing SDK types to workflow modules. */
public final class AgentScopeExecution implements AutoCloseable {
    private final ReActAgent core;
    private final HarnessAgent harness;
    private final java.util.Set<String> retiredInternalCalls;

    AgentScopeExecution(ReActAgent core) {
        this(core, java.util.Set.of());
    }

    AgentScopeExecution(ReActAgent core, java.util.Set<String> retiredInternalCalls) {
        this.core = core;
        this.harness = null;
        this.retiredInternalCalls = java.util.Set.copyOf(retiredInternalCalls);
    }

    AgentScopeExecution(HarnessAgent harness, java.util.Set<String> retiredInternalCalls) {
        this.core = null;
        this.retiredInternalCalls = java.util.Set.copyOf(retiredInternalCalls);
        this.harness = harness;
    }

    ReActAgent delegate() {
        return harness == null ? core : harness.getDelegate();
    }

    ReActAgent core() {
        return core;
    }

    public Flux<AgentEvent> stream(String query, Msg confirmation, RuntimeContext context) {
        return stream(query, confirmation, context, List.of());
    }

    Flux<AgentEvent> stream(String query, Msg confirmation, RuntimeContext context, List<AgentMessage> history) {
        return Flux.defer(() -> {
            var resumed = AgentScopeSessionRecovery.recover(delegate(), context, retiredInternalCalls, confirmation);
            var pending = AgentScopeSessionRecovery.pending(delegate(), context);
            if ((resumed == null
                            || resumed.getMetadata() == null
                            || !resumed.getMetadata().containsKey(Msg.METADATA_CONFIRM_RESULTS))
                    && !pending.isEmpty()) {
                return Flux.just(new io.agentscope.core.event.RequireUserConfirmEvent(
                        delegate().getAgentState(context).getReplyId(), pending));
            }
            com.fasterxml.jackson.databind.JsonNode schema = context.get("outputSchema");
            var messages = new ArrayList<Msg>(history.size() + 1);
            if (resumed == null) {
                for (var item : history)
                    messages.add(Msg.builder().role(MsgRole.valueOf(item.role().name()))
                            .textContent(item.content()).build());
                messages.add(new UserMessage(query));
            } else {
                messages.add(resumed);
            }
            if (schema != null) {
                return harness != null
                        ? harness.streamEvents(messages, schema, context)
                        : core.streamEvents(messages, schema, context);
            }
            return harness != null ? harness.streamEvents(messages, context) : core.streamEvents(messages, context);
        });
    }

    public void interrupt() {
        if (harness != null) harness.interrupt();
        else core.interrupt();
    }

    /** Keep the caller's reply intact while shrinking the final assistant message of this SDK session. */
    void projectReply(RuntimeContext context, String raw, String compact) {
        if (raw == null || raw.isBlank() || java.util.Objects.equals(raw, compact)) return;
        var agent = delegate();
        agent.updateAgentState(context, "chat_artifact_projection", state -> {
            var messages = state.contextMutable();
            for (int i = messages.size() - 1; i >= 0; i--) {
                var message = messages.get(i);
                if (message.getRole() == MsgRole.USER) break;
                if (message.getRole() != MsgRole.ASSISTANT) continue;
                if (raw.equals(message.getTextContent()))
                    messages.set(i, message.withContent(List.of(
                            io.agentscope.core.message.TextBlock.builder().text(compact).build())));
                break;
            }
        });
    }

    public void close() {
        if (harness != null) harness.close();
        else core.close();
    }
}
