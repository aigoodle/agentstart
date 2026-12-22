package io.aigoodle.workflow.chat;

import io.aigoodle.workflow.engine.NodeExecutionStatus;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.variable.VariablePool;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thread-safe token channel shared by streaming workflow nodes. Every accepted
 * chunk is accumulated for the final answer and optionally forwarded to an SSE
 * or other live consumer.
 */
public final class ChatStreamSink {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamSink.class);

    private final Consumer<String> liveConsumer;
    private final Consumer<NodeEvent> nodeConsumer;
    private final StringBuilder accumulatedText = new StringBuilder();
    private final Object monitor = new Object();

    private volatile boolean closed;

    public ChatStreamSink(Consumer<String> liveConsumer) {
        this(liveConsumer, null);
    }

    public ChatStreamSink(Consumer<String> liveConsumer, Consumer<NodeEvent> nodeConsumer) {
        this.liveConsumer = liveConsumer;
        this.nodeConsumer = nodeConsumer;
    }

    /** Internal callback only. The live variable pool is read synchronously, never serialized or persisted. */
    public record NodeEvent(
            String runId,
            NodeDef node,
            NodeExecutionStatus status,
            NodeResult result,
            VariablePool variables,
            String iterationNodeId,
            Integer iterationIndex) {}

    /** Iteration subgraphs may emit progress without changing how their answers are collected. */
    public ChatStreamSink nodeEventsOnly() {
        return nodeConsumer == null ? null : new ChatStreamSink(null, this::nodeChanged);
    }

    /** Status events are independent of text and must never reach accumulated() or model memory. */
    public void nodeChanged(NodeEvent event) {
        if (nodeConsumer == null || closed) return;
        synchronized (monitor) {
            if (closed) return;
            try {
                nodeConsumer.accept(event);
            } catch (RuntimeException failure) {
                log.debug("Streaming consumer rejected a node update: {}", failure.getMessage());
            }
        }
    }

    /** Returns whether a live consumer is attached and streaming should be enabled. */
    public boolean isStreaming() {
        return liveConsumer != null;
    }

    /** Accumulates and forwards a non-empty chunk unless the sink has been closed. */
    public void push(String chunk) {
        if (chunk == null || chunk.isEmpty() || closed) {
            return;
        }
        synchronized (monitor) {
            if (closed) {
                return;
            }
            accumulatedText.append(chunk);
            notifyLiveConsumer(chunk);
        }
    }

    /** Closes the sink; subsequent chunks are ignored. */
    public void close() {
        synchronized (monitor) {
            closed = true;
        }
    }

    /** Returns a stable snapshot of all chunks accepted so far. */
    public String accumulated() {
        synchronized (monitor) {
            return accumulatedText.toString();
        }
    }

    private void notifyLiveConsumer(String chunk) {
        if (liveConsumer == null) {
            return;
        }
        try {
            liveConsumer.accept(chunk);
        } catch (Exception consumerFailure) {
            // A disconnected live client must not fail the workflow itself.
            log.debug("Streaming consumer rejected a workflow chunk: {}", consumerFailure.getMessage());
        }
    }
}
