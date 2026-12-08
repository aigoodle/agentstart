package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThat;
import io.aigoodle.workflow.entity.WorkflowRunEntity;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkflowHistoryRecoveryTest {
    @Test
    void restoresTheOriginalQuestionAndOrderedAnswersFromLegacySummaries() {
        var run = new WorkflowRunEntity();
        run.setId("run"); run.setInputsJson("{\"query\":\"question\"}");
        run.setOutputsJson("{\"answer\":\"last answer\"}");
        run.setStepsJson("[{\"nodeType\":\"ANSWER\",\"outputSummary\":\"{\\\"answer\\\":\\\"first answer\\\"}\"},{\"nodeType\":\"ANSWER\",\"outputs\":{\"answer\":\"last answer\"}}]");
        var messages = WorkflowHistoryRecovery.messages(List.of(run), "app", 500);
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0)).containsEntry("content", "question").containsEntry("role", "USER");
        assertThat(messages.get(1)).containsEntry("content", "first answerlast answer")
                .containsEntry("role", "ASSISTANT").containsEntry("historyRecovered", true);
    }
}
