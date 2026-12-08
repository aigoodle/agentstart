package io.aigoodle.agent.observability;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.*;
import io.aigoodle.telemetry.api.*;
import java.util.*;

public final class TelemetryAgentInterceptor implements AgentRuntimeInterceptor {
    private final ObservationTracer tracer;

    public TelemetryAgentInterceptor(ObservationTracer tracer) {
        this.tracer = tracer;
    }

    public AgentResponse intercept(AgentRuntimeInvocation invocation, Chain chain) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put(
                "tenant_id",
                invocation.definition().getTenantId() == null
                        ? io.aigoodle.common.context.UserContextHolder.currentTenantId()
                        : invocation.definition().getTenantId());
        metadata.put("app_id", invocation.definition().getId());
        metadata.put("conversation_id", invocation.request().getConversationId());
        metadata.put("runtime_type", invocation.runtimeType());
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("query", invocation.request().getQuery());
        inputs.put("variables", invocation.request().getVariables());
        var observation = tracer.start("agent/" + invocation.definition().getName(), RunType.chain, inputs, metadata);
        try (var scope = ObservationContext.open(observation.context())) {
            AgentResponse response = chain.proceed(invocation);
            observation.outputs(Collections.singletonMap("text", response.getText()));
            Map<String, Object> end = new LinkedHashMap<>();
            end.put("agent_run_id", response.getRunId());
            end.put("conversation_id", response.getConversationId());
            observation.metadata(end);
            observation.end(
                    response.getStatus() == AgentResponse.Status.COMPLETED
                            ? "success"
                            : response.getStatus() == AgentResponse.Status.AWAITING_APPROVAL ? "waiting" : "error",
                    response.getError());
            return response;
        } catch (RuntimeException error) {
            observation.failure(error);
            throw error;
        }
    }
}
