package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.connector.execution.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class VideoGenerationNodeExecutorTest {
    @Test
    void resumesTheOriginalTaskAndExposesVideoUrlUnderResultData() {
        var context = ExecutionContext.start(Map.of(), "conversation", null);
        context.setTenantId("tenant");
        context.getPool().put("start", "subject", "cat");
        var calls = new AtomicInteger();
        var executor = new VideoGenerationNodeExecutor(request -> {
            assertThat(request.connector().externalForm()).isEqualTo("plugin:media.video");
            assertThat(request.arguments().get("prompt")).isEqualTo("A cat");
            assertThat(request.connectionId()).isNull();
            if (calls.getAndIncrement() == 0) {
                return new ConnectorResult(
                        true,
                        null,
                        null,
                        null,
                        Map.of(
                                "pluginTask",
                                Map.of(
                                        "pluginVersion",
                                        "1.0.0",
                                        "task",
                                        Map.of(
                                                "id",
                                                "task",
                                                "state",
                                                Map.of(),
                                                "nextPollAt",
                                                Instant.now().plusSeconds(5).toString()))));
            }
            assertThat(request.context().attributes().get("pluginTaskOperation"))
                    .isEqualTo("QUERY");
            return ConnectorResult.success(Map.of(
                    "taskId",
                    "task",
                    "status",
                    "SUCCEEDED",
                    "videoUrl",
                    "https://media.example/v.mp4",
                    "usage",
                    Map.of("duration", 5)));
        });
        var node = NodeDef.of("video", NodeType.VIDEO_GENERATION)
                .with("model", Map.of("modelId", "wan"))
                .with("prompt", "A {{#start.subject#}}")
                .with("connectionId", "stale-legacy-connection");
        assertThat(executor.execute(node, context).getWaitRequest()).isNotNull();
        context.getPool().put("start", "subject", "changed after submission");
        var completed = executor.execute(node, context);
        assertThat(completed.isFailed()).isFalse();
        var result = (Map<?, ?>) completed.getOutputs().get("result");
        assertThat(result.get("success")).isEqualTo(true);
        assertThat((Map<?, ?>) result.get("data"))
                .isEqualTo(Map.of(
                        "taskId",
                        "task",
                        "status",
                        "SUCCEEDED",
                        "videoUrl",
                        "https://media.example/v.mp4",
                        "usage",
                        Map.of("duration", 5)));
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void doesNotTurnUnknownOrRejectedVideoSubmissionIntoARetryableFailure() {
        var executor = new VideoGenerationNodeExecutor(
                request -> ConnectorResult.failure("video_unknown", "Submission outcome unknown", false));
        var result = executor.execute(
                NodeDef.of("video", NodeType.VIDEO_GENERATION).with("prompt", "cat"),
                ExecutionContext.start(Map.of(), "conversation", null));
        assertThat(result.isFailed()).isTrue();
        assertThat(result.getErrorCode()).isEqualTo("video_unknown");
        assertThat(result.getRetryable()).isFalse();
    }
}
