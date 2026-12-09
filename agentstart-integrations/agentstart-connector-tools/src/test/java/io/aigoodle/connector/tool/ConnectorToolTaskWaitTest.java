package io.aigoodle.connector.tool;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.connector.*;
import io.aigoodle.connector.execution.*;
import io.aigoodle.tool.execution.ToolExecutionContext;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConnectorToolTaskWaitTest {
    private ConnectorToolDefinition tool(ConnectorExecutionGateway gateway, Duration timeout) {
        var action = new ConnectorActionDefinition(
                "generate", "Generate", "Generate", null, null, false, timeout, ConnectorRiskLevel.WRITE, Map.of());
        var connector = new ConnectorDefinition(
                new ConnectorKey("plugin", "media.image"),
                "Image",
                "Image",
                "1",
                ConnectorSource.NATIVE,
                null,
                "media",
                null,
                List.of(action),
                ConnectorTrustLevel.REVIEWED,
                null,
                Map.of());
        return new ConnectorToolDefinition(connector, action, gateway, 0);
    }

    private ConnectorResult pending(String id) {
        return new ConnectorResult(
                true,
                null,
                List.of(),
                null,
                Map.of(
                        "pluginTask",
                        Map.of(
                                "artifactTransfer",
                                true,
                                "pluginVersion",
                                "1",
                                "task",
                                Map.of("id", id, "state", Map.of("status", "STORING")))));
    }

    private ToolExecutionContext context(String call) {
        return new ToolExecutionContext("agent-run", "tenant", "user", "conversation", Map.of("tool_call_id", call));
    }

    @Test
    void waitsForArtifactTransferAndRetriesQueriesWithoutResubmittingGeneration() {
        var requests = new ArrayList<ConnectorExecutionRequest>();
        var tool = tool(
                request -> {
                    requests.add(request);
                    return switch (requests.size()) {
                        case 1 -> pending("image");
                        case 2 -> ConnectorResult.failure("temporary", "Retry query", true);
                        case 3 -> pending("image");
                        default -> ConnectorResult.success(
                                Map.of("imageUrl", "managed-file", "files", List.of(Map.of("artifactId", "image"))));
                    };
                },
                Duration.ofSeconds(10));
        var result = tool.execute(Map.of("prompt", "portrait"), context("image-call"));
        assertEquals("managed-file", ((Map<?, ?>) result).get("imageUrl"));
        assertEquals(4, requests.size());
        assertNull(requests.getFirst().context().attributes().get("pluginTaskOperation"));
        for (var request : requests.subList(1, requests.size())) {
            assertEquals("QUERY", request.context().attributes().get("pluginTaskOperation"));
            assertEquals(requests.getFirst().arguments(), request.arguments());
            assertEquals("agent-run:image-call", request.context().executionId());
            assertEquals("tenant", request.context().tenantId());
        }
    }

    @Test
    void cancellationNeverStartsAnotherGeneration() {
        var count = new AtomicInteger();
        var tool = tool(
                request -> {
                    count.incrementAndGet();
                    Thread.currentThread().interrupt();
                    return pending("image");
                },
                Duration.ofSeconds(10));
        try {
            assertEquals(
                    "plugin_task_cancelled",
                    assertThrows(ConnectorException.class, () -> tool.execute(Map.of(), context("call")))
                            .code());
        } finally {
            Thread.interrupted();
        }
        assertEquals(1, count.get());
    }

    @Test
    void terminalFailureAndDeadlineNeverReturnAnUnusablePendingResult() {
        var count = new AtomicInteger();
        var failed = tool(
                request -> count.incrementAndGet() == 1
                        ? pending("image")
                        : ConnectorResult.failure("artifact_storage_failed", "Storage failed", false),
                Duration.ofSeconds(10));
        assertEquals(
                "artifact_storage_failed",
                assertThrows(ConnectorException.class, () -> failed.execute(Map.of(), context("one")))
                        .code());
        assertEquals(2, count.get());
        var expired = tool(request -> pending("image"), Duration.ofNanos(1));
        assertEquals(
                "plugin_task_timeout",
                assertThrows(ConnectorException.class, () -> expired.execute(Map.of(), context("two")))
                        .code());
    }

    @Test
    void pollingUsesBackoffAndDoesNotSpinOnStaleProviderTimestamps() {
        var stale = Map.of("task", Map.of("nextPollAt", "2000-01-01T00:00:00Z"));
        assertEquals(3000, ConnectorToolDefinition.pollDelay(3000, stale, 0));
        assertEquals(6000, ConnectorToolDefinition.pollDelay(3000, stale, 1));
        assertEquals(24000, ConnectorToolDefinition.pollDelay(3000, stale, 3));
        assertEquals(
                60000,
                ConnectorToolDefinition.pollDelay(
                        3000, Map.of("task", Map.of("nextPollAt", "2100-01-01T00:00:00Z")), 0));
        assertEquals(3000, ConnectorToolDefinition.pollDelay(3000, Map.of("task", Map.of("nextPollAt", "invalid")), 0));
    }

    @Test
    void exhaustedQueryRetriesReturnFailureWithoutResubmitting() {
        var count = new AtomicInteger();
        var tool = tool(
                request -> count.incrementAndGet() == 1
                        ? pending("image")
                        : ConnectorResult.failure("temporary", "Still unavailable", true),
                Duration.ofSeconds(10));
        assertEquals(
                "temporary",
                assertThrows(ConnectorException.class, () -> tool.execute(Map.of(), context("call")))
                        .code());
        assertEquals(5, count.get()); // One submission, one query and three query retries.
    }

    @Test
    void distinctToolCallsHaveDistinctStableExecutionIds() {
        var ids = new ArrayList<String>();
        var tool = tool(
                request -> {
                    ids.add(request.context().executionId());
                    return ConnectorResult.success(Map.of("ok", true));
                },
                Duration.ofSeconds(1));
        tool.execute(Map.of(), context("one"));
        tool.execute(Map.of(), context("two"));
        tool.execute(Map.of(), context("one"));
        assertEquals(List.of("agent-run:one", "agent-run:two", "agent-run:one"), ids);
    }
}
