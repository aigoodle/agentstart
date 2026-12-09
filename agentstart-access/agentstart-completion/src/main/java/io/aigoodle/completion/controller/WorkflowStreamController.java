package io.aigoodle.completion.controller;

import io.aigoodle.api.workflow.WorkflowRunRequest;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * Reactive (WebFlux/Netty) counterpart of the servlet
 * {@code io.aigoodle.web.controller.WorkflowStreamController}. The MVC
 * version is skipped on reactive hosts via {@code @ConditionalOnClass(SseEmitter)},
 * so this module owns the streaming workflow-run surface there — matching the
 * way {@link ChatController} owns chat streaming.
 * <p>
 * Event protocol (Dify-style, identical to the MVC controller and the chat
 * stream's {@code WorkflowStreamSession}): {@code workflow_started} → one
 * {@code node_finished} per executed node → {@code workflow_finished}. Each
 * node result is flushed to the stream as soon as the node completes, giving
 * the console debug panel live per-node observability.
 */
@RestController
@RequestMapping("${spring-agent.web.base-path:/agent-start}")
// MVC hosts already expose these routes through the web module's SseEmitter controller.
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnBean(WorkflowService.class)
public class WorkflowStreamController {

    private final WorkflowService workflowService;

    public WorkflowStreamController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping(value = "/workflows/run-graph/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> runGraphStream(@RequestBody WorkflowRunRequest request) {
        return SseBridge.stream(emitter -> {
            String runId = newRunId();
            emitter.event("workflow_started", startedPayload(runId, request.getConversationId()));
            WorkflowRunResult result = request.getGraph() != null
                    ? workflowService.runGraphForTenant(
                            request.getGraph(),
                            inputsOf(request),
                            request.getConversationId(),
                            io.aigoodle.common.context.UserContextHolder.currentTenantId(),
                            request.getAppId(),
                            step -> emitter.event("node_finished", nodePayload(runId, step)))
                    : workflowService.run(
                            request.getWorkflowId(),
                            inputsOf(request),
                            request.getConversationId(),
                            step -> emitter.event("node_finished", nodePayload(runId, step)));
            result = follow(result, emitter);
            if (!emitter.isCancelled())
                emitter.event(
                        result.getStatus() == io.aigoodle.workflow.engine.WorkflowRunStatus.WAITING
                                ? "workflow_paused"
                                : "workflow_finished",
                        result);
        });
    }

    @PostMapping(value = "/workflows/{id}/run/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> runStream(@PathVariable String id, @RequestBody WorkflowRunRequest request) {
        return SseBridge.stream(emitter -> {
            String runId = newRunId();
            emitter.event("workflow_started", startedPayload(runId, request.getConversationId()));
            WorkflowRunResult result = workflowService.run(
                    id,
                    inputsOf(request),
                    request.getConversationId(),
                    step -> emitter.event("node_finished", nodePayload(runId, step)));
            result = follow(result, emitter);
            if (!emitter.isCancelled())
                emitter.event(
                        result.getStatus() == io.aigoodle.workflow.engine.WorkflowRunStatus.WAITING
                                ? "workflow_paused"
                                : "workflow_finished",
                        result);
        });
    }

    @GetMapping(value = "/workflow-runs/{runId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> observeRun(@PathVariable String runId) {
        return SseBridge.stream(emitter -> {
            var initial =
                    workflowService.snapshot(io.aigoodle.common.context.UserContextHolder.currentTenantId(), runId);
            emitter.event("node_progress", initial.progress());
            // A reconnect replays current durable state, without submitting or resuming work.
            for (var step : initial.result().getSteps()) emitter.event("node_finished", nodePayload(runId, step));
            var result = follow(initial.result(), emitter);
            if (!emitter.isCancelled())
                emitter.event(
                        result.getStatus() == io.aigoodle.workflow.engine.WorkflowRunStatus.WAITING
                                ? "workflow_paused"
                                : "workflow_finished",
                        result);
        });
    }

    private WorkflowRunResult follow(WorkflowRunResult initial, SseBridge.Emit emitter) {
        if (!WorkflowService.automaticWait(initial)
                && initial.getStatus() != io.aigoodle.workflow.engine.WorkflowRunStatus.RUNNING) return initial;
        var sent = new java.util.HashSet<String>();
        if (initial.getSteps() != null)
            initial.getSteps().forEach(step -> sent.add(step.getNodeId() + ":" + step.getAttempt()));
        return workflowService.followAutomatic(
                io.aigoodle.common.context.UserContextHolder.currentTenantId(),
                initial,
                snapshot -> {
                    emitter.event("node_progress", snapshot.progress());
                    for (var step : snapshot.result().getSteps()) {
                        if (sent.add(step.getNodeId() + ":" + step.getAttempt()))
                            emitter.event("node_finished", nodePayload(initial.getRunId(), step));
                    }
                },
                emitter::isCancelled);
    }

    private static String newRunId() {
        return "debug-" + UUID.randomUUID();
    }

    private static Map<String, Object> startedPayload(String runId, String conversationId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("run_id", runId);
        payload.put("conversation_id", conversationId == null ? "" : conversationId);
        payload.put("created_at", System.currentTimeMillis() / 1000);
        return payload;
    }

    /**
     * Snake_case node payload matching the Dify {@code node_finished} shape used
     * by {@code WorkflowStreamSession} so chat and debug streams share one
     * client-side parser.
     */
    private static Map<String, Object> nodePayload(String runId, StepRecord step) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("run_id", runId);
        payload.put("node_id", step.getNodeId());
        payload.put("trace_id", step.getTraceId());
        payload.put("span_id", step.getSpanId());
        payload.put("iteration_node_id", step.getIterationNodeId());
        payload.put("iteration_index", step.getIterationIndex());
        payload.put(
                "node_type",
                step.getNodeType() == null ? null : step.getNodeType().name());
        payload.put("title", step.getTitle());
        payload.put("inputs", step.getInputs());
        payload.put("outputs", step.getOutputs());
        payload.put("handle", step.getHandle());
        payload.put("elapsed_ms", step.getElapsedMillis());
        payload.put("failed", step.isFailed());
        payload.put("error", step.getError());
        return payload;
    }

    private static Map<String, Object> inputsOf(WorkflowRunRequest request) {
        if (request.getData() != null) return request.getData();
        return request.getInputs() == null ? new HashMap<>() : request.getInputs();
    }
}
