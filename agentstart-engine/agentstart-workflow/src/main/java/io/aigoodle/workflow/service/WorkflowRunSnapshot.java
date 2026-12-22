package io.aigoodle.workflow.service;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.aigoodle.workflow.chat.WorkflowTaskCard;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import java.util.Map;

/** Read-only durable state. Progress contains public task metadata, never invocation credentials. */
public record WorkflowRunSnapshot(
        WorkflowRunResult result, Map<String, Object> progress, @JsonIgnore Map<String, WorkflowTaskCard> taskCards) {
    public WorkflowRunSnapshot(WorkflowRunResult result, Map<String, Object> progress) {
        this(result, progress, Map.of());
    }
}
