package io.aigoodle.runtime.agentscope;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;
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
            if (schema != null) {
                Msg message = resumed == null ? new io.agentscope.core.message.UserMessage(query) : resumed;
                return harness != null
                        ? harness.streamEvents(message, schema, context)
                        : core.streamEvents(message, schema, context);
            }
            if (harness != null)
                return resumed == null ? harness.streamEvents(query, context) : harness.streamEvents(resumed, context);
            return resumed == null ? core.streamEvents(query, context) : core.streamEvents(resumed, context);
        });
    }

    public void interrupt() {
        if (harness != null) harness.interrupt();
        else core.interrupt();
    }

    public void close() {
        if (harness != null) harness.close();
        else core.close();
    }
}
