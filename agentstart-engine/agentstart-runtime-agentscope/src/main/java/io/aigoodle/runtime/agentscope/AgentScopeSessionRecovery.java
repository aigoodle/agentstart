package io.aigoodle.runtime.agentscope;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.message.*;
import io.agentscope.core.util.MessageUtils;
import java.util.*;

/** Completes retired internal calls without executing them or changing business approvals. */
final class AgentScopeSessionRecovery {
    private AgentScopeSessionRecovery() {}

    static List<ToolUseBlock> pending(ReActAgent agent, RuntimeContext context) {
        return MessageUtils.extractPendingToolCalls(agent.getAgentState(context).getContext(), agent.getName()).stream()
                .filter(call -> call.getState() == ToolCallState.ASKING)
                .toList();
    }

    static Msg recover(ReActAgent agent, RuntimeContext context, Set<String> retired, Msg confirmation) {
        var skipped = new HashSet<String>();
        for (var call : pending(agent, context)) if (retired.contains(call.getName())) skipped.add(call.getId());
        if (skipped.isEmpty()) return confirmation;
        agent.updateAgentState(context, "platform.internal_tool_upgrade", state -> {
            for (var call : MessageUtils.extractPendingToolCalls(state.getContext(), agent.getName())) {
                if (!skipped.contains(call.getId()) || call.getState() != ToolCallState.ASKING) continue;
                String reason = call.getName().equals("wait_async_results")
                        ? "This obsolete SDK inbox wait has been retired. It cannot query platform plugin tasks. "
                                + "The original generation was already submitted and may be complete. Do not resubmit it. "
                                + "Use an existing completed image/file result from conversation context when available. "
                                + "Otherwise report the existing task ID and unknown status honestly."
                        : "Optional internal memory maintenance was skipped during a platform upgrade. "
                                + "Do not repeat this memory write. Finish the user's task using existing tool results.";
                var result = ToolResultBlock.text(reason)
                        .withIdAndName(call.getId(), call.getName())
                        .withState(ToolResultState.ERROR);
                state.contextMutable()
                        .add(Msg.builder()
                                .role(MsgRole.TOOL)
                                .name(agent.getName())
                                .content(List.of(result))
                                .metadata(Map.of("agentstart.internalToolUpgrade", true))
                                .build());
            }
        });
        org.slf4j.LoggerFactory.getLogger(AgentScopeSessionRecovery.class)
                .info("Retired pending internal calls in session {}: {}", context.getSessionId(), skipped);
        if (confirmation == null || confirmation.getMetadata() == null) return confirmation;
        var metadata = new LinkedHashMap<>(confirmation.getMetadata());
        if (metadata.get(Msg.METADATA_CONFIRM_RESULTS) instanceof List<?> results) {
            var retained = results.stream()
                    .filter(value -> !(value instanceof ConfirmResult decision)
                            || decision.getToolCall() == null
                            || !skipped.contains(decision.getToolCall().getId()))
                    .toList();
            if (retained.isEmpty()) metadata.remove(Msg.METADATA_CONFIRM_RESULTS);
            else metadata.put(Msg.METADATA_CONFIRM_RESULTS, retained);
        }
        return confirmation.withMetadata(metadata);
    }
}
