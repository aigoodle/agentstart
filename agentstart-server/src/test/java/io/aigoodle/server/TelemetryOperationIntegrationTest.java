package io.aigoodle.server;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.observability.TelemetryAgentInterceptor;
import io.aigoodle.agent.runtime.AgentRuntimeInvocation;
import io.aigoodle.observability.metering.ModelObservation;
import io.aigoodle.telemetry.api.*;
import io.aigoodle.telemetry.core.DefaultObservationTracer;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.execution.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import io.aigoodle.ai.embedding.EmbeddingResponse;
import io.aigoodle.ai.content.ContentBlock;
import io.aigoodle.ai.embedding.EmbeddingModel;

class TelemetryOperationIntegrationTest {
    @Test
    void toolRetriesHaveSeparateRunsAndPreserveFullOutputBeforeBusinessLimit() {
        List<RunUpdate> updates = new CopyOnWriteArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var properties = new ToolExecutionProperties();
        properties.setMaxRetries(1);
        properties.setMaxOutputChars(5);
        var attempts = new AtomicInteger();
        var parent = tracer.start("workflow", RunType.chain, Map.of(), Map.of("tenant_id", "t", "app_id", "a"));
        try (var gateway = new DefaultToolExecutionGateway(properties, List.of(), List.of());
                var scope = ObservationContext.open(parent.context())) {
            gateway.setObservationTracer(tracer);
            ToolDefinition tool = new ToolDefinition() {
                public String name() {
                    return "retry";
                }

                public String description() {
                    return "test";
                }

                public boolean idempotent() {
                    return true;
                }

                public Object execute(Map<String, Object> arguments) {
                    assertThat(ObservationContext.current()).isNotNull();
                    if (attempts.incrementAndGet() == 1) throw new IllegalStateException("retry");
                    return "full tool output";
                }
            };
            assertThat(gateway.execute(tool, Map.of("query", "actual"), ToolExecutionContext.anonymous()))
                    .isEqualTo("full \n...[tool output truncated]");
        }
        var terminals = updates.stream()
                .map(RunUpdate::run)
                .filter(r -> r.runType() == RunType.tool && r.endTime() != null)
                .toList();
        assertThat(terminals).hasSize(2);
        assertThat(terminals.getFirst().status()).isEqualTo("error");
        assertThat(terminals.getLast().status()).isEqualTo("success");
        assertThat(terminals.getLast().outputs()).containsEntry("output", "full tool output");
        assertThat(terminals.getFirst().id()).isNotEqualTo(terminals.getLast().id());
        assertThat(terminals).allSatisfy(r -> {
            assertThat(r.traceId()).isEqualTo(parent.context().traceId());
            assertThat(r.inputs()).containsEntry("query", "actual");
        });
        parent.success();
    }

    @Test
    void nestedAgentAndEmbeddingOperationsKeepWorkflowOwnershipAndActualInputs() {
        List<RunUpdate> updates = new CopyOnWriteArrayList<>();
        var tracer = new DefaultObservationTracer(updates::addAll);
        var parent = tracer.start("workflow", RunType.chain, Map.of(), Map.of("tenant_id", "t", "app_id", "workflow"));
        var embedding = mock(EmbeddingModel.class);
        String document = "embedding input";
        double[] vector = new double[] {1, 2};
        when(embedding.embed(any(ContentBlock.class))).thenReturn(reactor.core.publisher.Mono.just(new EmbeddingResponse(vector,null)));
        var tracedEmbedding = ModelObservation.embedding(embedding, io.aigoodle.model.provider.ModelEndpoint.builder().providerName("provider").modelName("model").tenantId("t").build(), null, tracer);
        var definition = AgentDefinition.builder()
                .id("agent")
                .tenantId("resource-owner")
                .name("child")
                .build();
        var invocation =
                new AgentRuntimeInvocation("NATIVE", definition, AgentRequest.of("actual question"), null, null);
        try (var scope = ObservationContext.open(parent.context())) {
            var response = new TelemetryAgentInterceptor(tracer).intercept(invocation, ignored -> {
                assertThat(tracedEmbedding.embed(document).block().getEmbedding()).containsExactly(1,2);
                return AgentResponse.forConversation("c").complete("answer");
            });
            assertThat(response.getText()).isEqualTo("answer");
        }
        var agent = updates.stream()
                .map(RunUpdate::run)
                .filter(r -> r.name().equals("agent/child") && r.endTime() != null)
                .findFirst()
                .orElseThrow();
        var embed = updates.stream()
                .map(RunUpdate::run)
                .filter(r -> r.runType() == RunType.embedding && r.endTime() != null)
                .findFirst()
                .orElseThrow();
        assertThat(agent.inputs()).containsEntry("query", "actual question");
        assertThat(agent.outputs()).containsEntry("text", "answer");
        assertThat(agent.metadata()).containsEntry("tenant_id", "t").containsEntry("app_id", "workflow");
        assertThat(embed.parentRunId()).isEqualTo(agent.id());
        assertThat(embed.inputs()).containsEntry("texts", List.of("embedding input"));
        assertThat(embed.outputs()).containsEntry("dimensions", 2);
        assertThat(ObservationContext.current()).isNull();
        parent.success();
    }
}
