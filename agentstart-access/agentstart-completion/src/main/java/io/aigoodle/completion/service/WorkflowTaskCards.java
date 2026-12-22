package io.aigoodle.completion.service;

import io.aigoodle.completion.common.SseBridge;
import io.aigoodle.workflow.chat.ChatStreamSink.NodeEvent;
import io.aigoodle.workflow.chat.WorkflowTaskCard;
import io.aigoodle.workflow.engine.NodeExecutionStatus;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.engine.WorkflowRunStatus;
import io.aigoodle.workflow.service.WorkflowRunSnapshot;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** One stream owns its cards. Attempts and plugin polls advance a card, branches and items do not share one. */
final class WorkflowTaskCards {
    private final SseBridge.Emit emitter;
    private final String taskId;
    private final Map<Key, Card> cards = new LinkedHashMap<>();
    private boolean closed;

    WorkflowTaskCards(SseBridge.Emit emitter, String taskId) {
        this.emitter = emitter;
        this.taskId = taskId;
    }

    synchronized void accept(NodeEvent event) {
        if (closed || emitter.isCancelled()) return;
        Key key = new Key(event.runId(), event.node().getId(), event.iterationNodeId(), event.iterationIndex());
        if (event.status() == NodeExecutionStatus.RUNNING) {
            var card = cards.computeIfAbsent(key, identity -> {
                var definition = WorkflowTaskCard.resolve(event.node(), event.variables());
                return definition == null ? null : new Card(identity, definition);
            });
            if (card != null && (card.stage == null || card.retrying)) {
                card.retrying = false;
                card.progress(card.definition.runningText());
            }
            return;
        }
        Card card = cards.get(key);
        if (card == null || card.terminal) return;
        switch (event.status()) {
            case RETRYING -> {
                card.retrying = true;
                card.progress("正在重试");
            }
            case COMPLETED -> card.finish("SUCCEEDED", event.result().getOutputs(), false);
            case FAILED -> card.finish(
                    "FAILED", null, Boolean.TRUE.equals(event.result().getRetryable()));
            case CANCELLED -> card.finish("CANCELLED", null, false);
            default -> {
                /* A WAITING step is not terminal. The durable heartbeat reports the actual stage. */
            }
        }
    }

    synchronized void heartbeat(WorkflowRunSnapshot snapshot) {
        if (closed || emitter.isCancelled()) return;
        var result = snapshot.result();
        snapshot.taskCards().forEach((id, definition) -> {
            var key = new Key(result.getRunId(), id, null, null);
            if (!cards.containsKey(key)) {
                var card = new Card(key, definition);
                cards.put(key, card);
                card.progress(definition.runningText());
            }
        });
        if (cards.isEmpty()) return;
        var progress = snapshot.progress();
        if (progress.get("node_id") instanceof String nodeId) {
            Card card = cards.get(new Key(snapshot.result().getRunId(), nodeId, null, null));
            if (card != null && !card.terminal) {
                String stage =
                        switch (String.valueOf(progress.get("status"))) {
                            case "SUBMITTING" -> "正在提交生成任务";
                            case "QUEUED", "PENDING" -> "生成任务排队中";
                            case "RUNNING" -> card.definition.runningText();
                            case "STORING" -> "正在保存创作成果";
                            default -> null;
                        };
                if (stage != null) card.progress(stage);
            }
        }
        // An automatic resume can run on another worker. Reconcile only durable terminal steps,
        // never the ordinary live StepRecord emitted before retry and wait decisions.
        if (result.getSteps() == null) return;
        for (var step : result.getSteps()) {
            if (step.getNodeId().equals(result.getWaitingNodeId())) continue;
            Card card = cards.get(
                    new Key(result.getRunId(), step.getNodeId(), step.getIterationNodeId(), step.getIterationIndex()));
            if (card == null || card.terminal) continue;
            if (!step.isFailed()) card.finish("SUCCEEDED", step.getOutputs(), false);
            else if (result.getStatus() == WorkflowRunStatus.CANCELLED) card.finish("CANCELLED", null, false);
            else if (result.getStatus() == WorkflowRunStatus.FAILED) card.finish("FAILED", null, false);
        }
    }

    synchronized void close(WorkflowRunResult result) {
        closed = true;
        if (result != null
                && (result.getStatus() == WorkflowRunStatus.WAITING
                        || result.getStatus() == WorkflowRunStatus.RUNNING
                        || result.getStatus() == WorkflowRunStatus.PAUSED)) return;
        boolean cancelled = result != null && result.getStatus() == WorkflowRunStatus.CANCELLED;
        for (Card card : cards.values()) {
            if (!card.terminal) card.finish(cancelled ? "CANCELLED" : "FAILED", null, false);
        }
    }

    private record Key(String runId, String nodeId, String iterationNodeId, Integer iterationIndex) {
        String cardId() {
            return "card_" + UUID.nameUUIDFromBytes(toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private final class Card {
        private final Key key;
        private final WorkflowTaskCard definition;
        private int seq;
        private String stage;
        private boolean terminal;
        private boolean retrying;

        private Card(Key key, WorkflowTaskCard definition) {
            this.key = key;
            this.definition = definition;
        }

        private void progress(String text) {
            if (terminal || text.equals(stage)) return;
            stage = text;
            if (definition.showOnStart()) emit("RUNNING", null, false);
        }

        private void finish(String status, Map<String, Object> outputs, boolean retryable) {
            if (terminal) return;
            terminal = true;
            if (seq == 0 && !definition.showOnSuccess() && "SUCCEEDED".equals(status)) return;
            stage = switch (status) {
                case "SUCCEEDED" -> "已完成";
                case "CANCELLED" -> "已取消";
                default -> "创作失败";
            };
            emit(status, outputs, retryable);
        }

        private void emit(String status, Map<String, Object> outputs, boolean retryable) {
            var payload = new LinkedHashMap<String, Object>();
            payload.put("task_id", taskId);
            payload.put("run_id", key.runId());
            payload.put("node_id", key.nodeId());
            if (key.iterationNodeId() != null) {
                payload.put("iteration_node_id", key.iterationNodeId());
                payload.put("iteration_index", key.iterationIndex());
            }
            payload.put("cardId", key.cardId());
            payload.put("seq", ++seq);
            payload.put("type", definition.type());
            payload.put("title", definition.title());
            payload.put("status", status);
            payload.put("stage", stage);
            payload.put("showOnSuccess", definition.showOnSuccess());
            if (!definition.parameters().isEmpty()) payload.put("parameters", definition.parameters());
            if ("SUCCEEDED".equals(status) && definition.showOnSuccess()) {
                var files = definition.files(outputs);
                if (!files.isEmpty()) payload.put("result", Map.of("files", files));
            } else if ("FAILED".equals(status)) {
                payload.put("error", Map.of("message", "创作失败，请查看运行记录。", "retryable", retryable));
            }
            emitter.event(seq == 1 ? "task_card" : "task_status", payload);
        }
    }
}
