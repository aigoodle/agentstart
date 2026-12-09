package io.aigoodle.workflow.service;

import io.aigoodle.workflow.engine.WorkflowRunResult;
import java.util.Map;

/** Read-only durable state. Progress contains public task metadata, never invocation credentials. */
public record WorkflowRunSnapshot(WorkflowRunResult result, Map<String, Object> progress) {}
