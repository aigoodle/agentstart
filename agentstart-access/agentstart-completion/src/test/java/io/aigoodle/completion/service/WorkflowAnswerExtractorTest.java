package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThat;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WorkflowAnswerExtractorTest {
    @Test
    void keepsEveryAnswerInExecutionOrderInsteadOfOnlyTheLastOutput() {
        var first = StepRecord.completed(NodeDef.of("answer-1", NodeType.ANSWER), NodeResult.of("answer", "第一段"), 1);
        var second = StepRecord.completed(NodeDef.of("answer-2", NodeType.ANSWER), NodeResult.of("answer", "第二段"), 1);
        var result = WorkflowRunResult.forRun("run", new ArrayList<>(List.of(first, second)))
                .succeed(Map.of("answer", "第二段"));
        assertThat(WorkflowAnswerExtractor.extract(result)).isEqualTo("第一段第二段");
    }
}
