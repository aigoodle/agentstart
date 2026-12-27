package io.aigoodle.completion.service;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.entity.WorkflowRunEntity;
import java.util.*;

/** Read compatibility for executions written before permanent chat transcripts existed. */
final class WorkflowHistoryRecovery {
    private WorkflowHistoryRecovery() {}

    static List<Map<String, Object>> messages(List<WorkflowRunEntity> runs, String appId, int limit) {
        return messages(runs, appId, limit, Map.of());
    }

    static List<Map<String, Object>> messages(List<WorkflowRunEntity> runs, String appId, int limit, Map<String, String> compact) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (var run : runs) {
            Map<String, Object> input = object(run.getInputsJson());
            String question = text(input.get("query"));
            if (question.isBlank()) continue;
            add(result, run, appId, "USER", question);
            if (compact.containsKey(run.getId())) {
                add(result, run, appId, "ASSISTANT", compact.get(run.getId()));
                continue;
            }
            StringBuilder answer = new StringBuilder();
            boolean suppressed = false;
            try {
                for (Object raw : JsonUtils.parse(run.getStepsJson(), List.class)) {
                    if (!(raw instanceof Map<?, ?> step) || !"ANSWER".equals(step.get("nodeType")) || Boolean.TRUE.equals(step.get("failed"))) continue;
                    if (Boolean.FALSE.equals(step.get("recordToMemory"))) {
                        suppressed = true;
                        continue;
                    }
                    Object output = step.get("outputs");
                    Map<?, ?> values = output instanceof Map<?, ?> map ? map : object(text(step.get("outputSummary")));
                    answer.append(text(values.get("answer")));
                }
            } catch (RuntimeException ignored) { /* Older summaries may have been truncated. */ }
            if (answer.isEmpty() && !suppressed) {
                Map<String, Object> output = object(run.getOutputsJson());
                for (String key : List.of("answer", "text", "output", "result")) {
                    if (output.get(key) != null) { answer.append(output.get(key)); break; }
                }
            }
            if (!answer.isEmpty()) add(result, run, appId, "ASSISTANT", answer.toString());
        }
        return result.stream().skip(Math.max(0, result.size() - limit)).toList();
    }

    private static Map<String, Object> object(String raw) {
        try { return raw == null ? Map.of() : JsonUtils.parseMap(raw); }
        catch (RuntimeException ignored) { return Map.of(); }
    }

    private static String text(Object value) { return value == null ? "" : value.toString(); }

    private static void add(List<Map<String, Object>> messages, WorkflowRunEntity run, String appId, String role, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("id", run.getId() + ":" + role);
        message.put("runId", run.getId());
        message.put("role", role); message.put("content", content);
        message.put("sourceAppId", appId); message.put("historyRecovered", true);
        message.put("createdAt", run.getCreatedAt() == null ? null : run.getCreatedAt().toString());
        messages.add(message);
    }
}
