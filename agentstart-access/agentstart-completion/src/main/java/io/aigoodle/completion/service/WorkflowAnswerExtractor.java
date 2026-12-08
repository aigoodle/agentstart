package io.aigoodle.completion.service;

import io.aigoodle.workflow.engine.WorkflowRunResult;

/** Uses the same ordered answer representation as workflow execution logs. */
final class WorkflowAnswerExtractor {
    private WorkflowAnswerExtractor() {}
    static String extract(WorkflowRunResult result) { return result.answer(); }
}
