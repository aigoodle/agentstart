package io.aigoodle.workflow.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.mapper.*;
import io.aigoodle.workflow.node.WorkflowWaitRequest;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class WorkflowHeartbeatTest {
    @Test
    void observesDurableStatusUntilCompleteWithoutResumingWork() {
        var runner = mock(PersistentWorkflowRunner.class);
        var service = new WorkflowService(
                mock(WorkflowMapper.class), mock(WorkflowRunMapper.class), mock(WorkflowEngine.class), runner);
        var waiting = WorkflowRunResult.forRun("run", List.of())
                .waiting(
                        "video",
                        new WorkflowWaitRequest(
                                NodeType.SLEEP_UNTIL,
                                "plugin:run:video",
                                Map.of(),
                                Instant.now().plusSeconds(30),
                                Instant.now().plusSeconds(2),
                                "private"),
                        Map.of());
        var done =
                WorkflowRunResult.forRun("run", List.of()).succeed(Map.of("videoUrl", "https://media.example/v.mp4"));
        when(runner.snapshot("default", "run"))
                .thenReturn(
                        new WorkflowRunSnapshot(waiting, Map.of("status", "RUNNING")),
                        new WorkflowRunSnapshot(done, Map.of("status", "SUCCEEDED")));
        var received = new ArrayList<WorkflowRunSnapshot>();
        assertThat(service.followAutomatic("default", waiting, received::add, () -> false))
                .isSameAs(done);
        assertThat(received).hasSize(2);
        verify(runner, never()).resume(anyString(), anyString(), any());
        verify(runner).detachStream("run");
    }

    @Test
    void disconnectedObserverDoesNotResumeOrCancelTheWorkflow() {
        var runner = mock(PersistentWorkflowRunner.class);
        var service = new WorkflowService(
                mock(WorkflowMapper.class), mock(WorkflowRunMapper.class), mock(WorkflowEngine.class), runner);
        var running = WorkflowRunResult.forRun("run", List.of());
        assertThat(service.followAutomatic(
                        "default",
                        running,
                        snapshot -> {
                            throw new AssertionError();
                        },
                        () -> true))
                .isSameAs(running);
        verify(runner).detachStream("run");
        verifyNoMoreInteractions(runner);
    }
}
