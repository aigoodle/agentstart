package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.workflow.chat.ChatStreamSink.NodeEvent;
import io.aigoodle.workflow.chat.WorkflowTaskCard;
import io.aigoodle.workflow.engine.NodeExecutionStatus;
import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.engine.WorkflowRunStatus;
import io.aigoodle.workflow.graph.EdgeDef;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.node.WorkflowWaitRequest;
import io.aigoodle.workflow.node.builtin.EndNodeExecutor;
import io.aigoodle.workflow.node.builtin.StartNodeExecutor;
import io.aigoodle.workflow.service.WorkflowRunSnapshot;
import io.aigoodle.workflow.variable.VariablePool;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class WorkflowTaskCardTest {
    @Test
    void imageCardArrivesBeforeInvocationAndSurvivesARetryWithoutASecondCardOrText() throws Exception {
        var entered = new CountDownLatch(1);
        var firstCard = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        var engine = engine(() -> {
            if (firstCard.getCount() != 0) return NodeResult.permanentFailure("order", "late task_card");
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) return NodeResult.failure("timed out");
            } catch (InterruptedException interrupted) {
                return NodeResult.failure("interrupted");
            }
            if (attempts.incrementAndGet() == 1) return NodeResult.transientFailure("temporary", "secret receipt");
            return NodeResult.of("result", Map.of("data", Map.of("files", List.of(file("image")))));
        });
        var node = media("photo", "media.image")
                .with("maxAttempts", 2)
                .with("inputs", Map.of("size", "{{#sys.size#}}", "prompt", "private", "model", "secret"))
                .with(
                        "taskCard",
                        Map.of("title", "宣传图", "runningText", "正在绘制", "resultSelector", List.of("result", "data")));
        var graph = graph(node);
        var future = SseBridge.stream(emitter -> {
                    var session = session(emitter);
                    var result =
                            engine.run(graph, Map.of("size", "1024x1024"), "c", session::nodeFinished, session.sink());
                    assertThat(session.complete(result)).isEqualTo("最终回复");
                    assertThat(session.sink().accumulated()).isEmpty();
                })
                .doOnNext(event -> {
                    if ("task_card".equals(event.event())) firstCard.countDown();
                })
                .collectList()
                .toFuture();
        try {
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(future.isDone()).isFalse();
        } finally {
            release.countDown();
        }
        var events = future.get(5, TimeUnit.SECONDS);
        assertThat(events)
                .extracting(event -> event.event())
                .containsSubsequence(
                        "workflow_started", "task_card", "task_status", "workflow_finished", "message_end");
        var cards = events.stream()
                .filter(event -> event.event().startsWith("task_"))
                .map(event -> (Map<?, ?>) event.data())
                .toList();
        assertThat(cards).hasSize(4);
        assertThat(cards.stream().map(card -> card.get("cardId")).distinct().count())
                .isOne();
        assertThat(cards.stream().map(card -> (int) card.get("seq"))).containsExactly(1, 2, 3, 4);
        assertThat(cards.stream().map(card -> (String) card.get("stage")))
                .containsExactly("正在绘制", "正在重试", "正在绘制", "已完成");
        assertThat(cards.getFirst().get("type")).isEqualTo("image");
        assertThat(cards.getFirst().get("title")).isEqualTo("宣传图");
        assertThat(cards.getFirst().get("parameters")).isEqualTo(Map.of("size", "1024x1024"));
        assertThat(cards.getLast().get("status")).isEqualTo("SUCCEEDED");
        assertThat(cards.toString()).contains("/media/image").doesNotContain("secret", "private", "receipt");
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void resumptionsAndDuplicateHeartbeatsNeverRegressOrReopenADigitalHumanCard() {
        var events = new Events();
        var session = session(events);
        var node = media("render", "media.video")
                .with(
                        "inputs",
                        Map.of("parameters", Map.of("resolution", "720P", "narration", Map.of("text", "private"))));
        var running = event(node, NodeExecutionStatus.RUNNING, null, null);
        session.sink().nodeChanged(running);
        session.sink().nodeChanged(event(node, NodeExecutionStatus.WAITING, NodeResult.empty(), null));
        var pending = WorkflowRunResult.forRun("run", List.of());
        for (String status : List.of("QUEUED", "QUEUED", "RUNNING", "STORING", "STORING")) {
            session.heartbeat(new WorkflowRunSnapshot(
                    pending, Map.of("node_id", "render", "status", status, "message", "secret")));
            session.sink().nodeChanged(running);
        }
        var saved = NodeResult.of("files", List.of(file("video")));
        var done = WorkflowRunResult.forRun("run", List.of(StepRecord.completed(node, saved, 12)))
                .succeed(Map.of("answer", "已保存"));
        session.heartbeat(new WorkflowRunSnapshot(done, Map.of("status", "SUCCEEDED")));
        session.sink().nodeChanged(event(node, NodeExecutionStatus.COMPLETED, saved, null));
        session.sink().nodeChanged(running);
        session.complete(done);
        assertThat(events.names)
                .containsExactly("task_card", "task_status", "task_status", "task_status", "task_status");
        assertThat(events.payloads.stream().map(payload -> (String) payload.get("stage")))
                .containsExactly("正在生成数字人视频", "生成任务排队中", "正在生成数字人视频", "正在保存创作成果", "已完成");
        assertThat(events.payloads.getFirst().get("type")).isEqualTo("digital-human");
        assertThat(events.payloads.getFirst().get("parameters")).isEqualTo(Map.of("resolution", "720P"));
        assertThat(events.payloads.toString()).contains("/media/video").doesNotContain("secret", "private");
    }

    @Test
    void durableDiscoveryReplaysNewNodesAndNeverCompletesTheCurrentWait() {
        var events = new Events();
        var session = session(events);
        var node = media("compose", "media.compose");
        var card = WorkflowTaskCard.resolve(node, new VariablePool());
        var pendingStep = StepRecord.completed(node, NodeResult.empty(), 0);
        var waiting = WorkflowRunResult.forRun("run", List.of(pendingStep)).waiting("compose", null, Map.of());
        session.heartbeat(new WorkflowRunSnapshot(waiting, Map.of(), Map.of("compose", card)));
        assertThat(events.names).containsExactly("task_card");
        var done = WorkflowRunResult.forRun(
                        "run", List.of(StepRecord.completed(node, NodeResult.of("files", List.of(file("video"))), 1)))
                .succeed(Map.of());
        session.heartbeat(new WorkflowRunSnapshot(done, Map.of(), Map.of("compose", card)));
        session.complete(done);
        assertThat(events.names).containsExactly("task_card", "task_status");
        assertThat(events.payloads.getLast().toString()).contains("/media/video");
    }

    @Test
    void automaticPollsDoNotFinishTheMediaNodeOrItsDownstreamPlaceholders() {
        var finished = new ArrayList<String>();
        var session = session((name, data) -> {
            if ("node_finished".equals(name)) finished.add((String) ((Map<?, ?>) data).get("node_id"));
        });
        var render = media("render", "media.video");
        var end = NodeDef.of("end", NodeType.END);
        var wait = new WorkflowWaitRequest(NodeType.SLEEP_UNTIL, "poll", Map.of(), null, null, "token");
        var attempt = StepRecord.completed(render, NodeResult.waiting(wait), 1);
        session.nodeFinished(attempt);
        var held = StepRecord.completed(end, NodeResult.failure("not scheduled"), 0);
        var pending = WorkflowRunResult.forRun("run", List.of(attempt, held)).waiting("render", wait, Map.of());
        session.heartbeat(new WorkflowRunSnapshot(pending, Map.of()));
        assertThat(finished).isEmpty();

        var result = StepRecord.completed(render, NodeResult.of("files", List.of(file("video"))), 42);
        var done = WorkflowRunResult.forRun(
                        "run", List.of(result, StepRecord.completed(end, NodeResult.of("answer", "成片"), 1)))
                .succeed(Map.of());
        session.nodeFinished(result);
        session.heartbeat(new WorkflowRunSnapshot(done, Map.of()));
        assertThat(finished).containsExactly("render", "end");
    }

    @Test
    void parallelCardsAndIterationItemsKeepSeparateIdentityEvenWhenCancelledOrFailed() {
        var events = new Events();
        var session = session(events);
        var image = media("a", "media.image");
        var video = NodeDef.of("b", NodeType.VIDEO_GENERATION);
        var sink = session.sink();
        sink.nodeChanged(event(image, NodeExecutionStatus.RUNNING, null, 0));
        sink.nodeChanged(event(image, NodeExecutionStatus.RUNNING, null, 1));
        sink.nodeChanged(event(video, NodeExecutionStatus.RUNNING, null, null));
        sink.nodeChanged(
                event(image, NodeExecutionStatus.COMPLETED, NodeResult.of("files", List.of(file("image"))), 1));
        sink.nodeChanged(event(video, NodeExecutionStatus.FAILED, NodeResult.permanentFailure("bad", "secret"), null));
        session.complete(WorkflowRunResult.forRun("run", List.of())
                .terminate(WorkflowRunStatus.CANCELLED, "cancelled", Map.of()));
        var ids = events.payloads.stream()
                .map(payload -> (String) payload.get("cardId"))
                .toList();
        assertThat(ids.subList(0, 3)).doesNotHaveDuplicates();
        assertThat(ids.subList(3, 6)).containsExactly(ids.get(1), ids.get(2), ids.get(0));
        assertThat(events.payloads.stream().map(payload -> (String) payload.get("status")))
                .containsExactly("RUNNING", "RUNNING", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED");
        assertThat(events.payloads.get(4).get("error").toString())
                .contains("retryable=false")
                .doesNotContain("secret");
    }

    @Test
    void respectsDisabledDeferredAndIntermediateSettingsAndOnlyProjectsReadyManagedFiles() {
        var events = new Events();
        var sink = session(events).sink();
        var disabled = media("none", "media.image").with("taskCard", Map.of("enabled", false));
        var deferred = media("custom", "other")
                .with(
                        "taskCard",
                        Map.of("enabled", true, "showOnStart", false, "resultSelector", List.of("custom", "selected")));
        var intermediate = media("intermediate", "media.compose").with("taskCard", Map.of("showOnSuccess", false));
        var output = NodeResult.of(
                        "selected",
                        List.of(
                                file("video"),
                                Map.of("url", "/secret", "artifactId", "2", "kind", "video", "status", "STORING"),
                                Map.of("url", "https://vendor.test/?secret", "artifactId", "3", "kind", "video")))
                .output("files", List.of(file("image")));
        for (var node : List.of(disabled, deferred, intermediate)) {
            sink.nodeChanged(event(node, NodeExecutionStatus.RUNNING, null, null));
            sink.nodeChanged(event(node, NodeExecutionStatus.COMPLETED, output, null));
        }
        assertThat(events.names).containsExactly("task_card", "task_card", "task_status");
        assertThat(events.payloads.getFirst().get("status")).isEqualTo("SUCCEEDED");
        assertThat(events.payloads.getFirst().toString())
                .contains("/media/video")
                .doesNotContain("secret", "/media/image");
        assertThat(events.payloads.getLast().get("showOnSuccess")).isEqualTo(false);
        assertThat(events.payloads.getLast().get("result")).isNull();
    }

    private static NodeEvent event(NodeDef node, NodeExecutionStatus status, NodeResult result, Integer index) {
        return new NodeEvent("run", node, status, result, new VariablePool(), index == null ? null : "each", index);
    }

    private static Map<String, Object> file(String kind) {
        return Map.of("artifactId", "1", "url", "/media/" + kind, "kind", kind, "metadata", "secret");
    }

    private static NodeDef media(String id, String plugin) {
        return NodeDef.of(id, NodeType.CONNECTOR)
                .with("provider", "plugin")
                .with("connectorId", plugin)
                .with("actionId", "media.compose".equals(plugin) ? "compose" : "generate");
    }

    @Test
    void organizationWaitOnlyPublishesTheSafeReferenceAndClosesTheCurrentStream() {
        Map<String, Object> sent = new java.util.LinkedHashMap<>();
        var stream = session(sent::put);
        var wait = new WorkflowWaitRequest(NodeType.ORG_TASK, "internal", Map.of(
                "workItemId", "work-1", "sensitive", "private"), null, null, null);
        var result = WorkflowRunResult.forRun("run-1", List.of()).waiting("org", wait, Map.of());
        assertThat(stream.complete(result)).contains("#/organization?view=inbox&workItem=work-1")
                .doesNotContain("internal", "private");
        assertThat(sent.get("organization_task")).isEqualTo(Map.of(
                "workItemId", "work-1", "run_id", "run-1", "node_id", "org", "status", "WAITING"));
        assertThat(sent).containsKeys("workflow_paused", "message_end").doesNotContainKey("human_input_required");
    }

    @Test
    void blockingOrganizationWaitReturnsTheTaskInsteadOfAFailure() {
        var service = org.mockito.Mockito.mock(io.aigoodle.workflow.service.WorkflowService.class);
        var wait = new WorkflowWaitRequest(NodeType.ORG_TASK, "internal", Map.of(
                "workItemId", "work-2", "sensitive", "private"), null, null, null);
        var result = WorkflowRunResult.forRun("run-2", List.of()).waiting("org", wait, Map.of());
        org.mockito.Mockito.when(service.prepareChat(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyMap()))
                .thenAnswer(call -> new io.aigoodle.workflow.service.WorkflowService.PreparedChat(
                        "published", call.getArgument(4), (listener, sink) -> result));
        var app = new AppEntity();
        app.setTenantId(io.aigoodle.common.context.UserContextHolder.currentTenantId());
        app.setWorkflowId("published");
        var response = new WorkflowChatGenerator(service, null).generateBlocking(app, new OpenAIChatRequest());
        assertThat(response.getRunId()).isEqualTo("run-2");
        assertThat(response.getOutputs()).isEqualTo(Map.of("status", "WAITING", "workItemId", "work-2"));
    }

    private static WorkflowStreamSession session(SseBridge.Emit emitter) {
        var app = new AppEntity();
        app.setId("app");
        var session = new WorkflowStreamSession(
                app, new OpenAIChatRequest(), new WorkflowChatContext("workflow", "c", Map.of()), emitter);
        session.start();
        return session;
    }

    private static WorkflowGraph graph(NodeDef node) {
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(node);
        graph.addNode(NodeDef.of("end", NodeType.END).with("outputs", Map.of("answer", "最终回复")));
        graph.addEdge(EdgeDef.of("start", node.getId()));
        graph.addEdge(EdgeDef.of(node.getId(), "end"));
        return graph;
    }

    private static WorkflowEngine engine(Supplier<NodeResult> result) {
        var connector = new NodeExecutor() {
            public NodeType type() {
                return NodeType.CONNECTOR;
            }

            public NodeResult execute(NodeDef node, ExecutionContext context) {
                return result.get();
            }
        };
        return new WorkflowEngine(
                new NodeExecutorRegistry(List.of(new StartNodeExecutor(), connector, new EndNodeExecutor())));
    }

    private static class Events implements SseBridge.Emit {
        private final List<String> names = new ArrayList<>();
        private final List<Map<?, ?>> payloads = new ArrayList<>();

        @Override
        public void event(String name, Object data) {
            if (name.startsWith("task_")) {
                names.add(name);
                payloads.add((Map<?, ?>) data);
            }
        }
    }
}
