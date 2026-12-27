package io.aigoodle.completion.service;

import io.aigoodle.workflow.engine.WorkflowRunResult;

/** Uses the same ordered answer representation as workflow execution logs. */
final class WorkflowAnswerExtractor {
    private WorkflowAnswerExtractor() {}
    static String extract(WorkflowRunResult result) { return result.answer(); }

    static String extract(WorkflowRunResult result, ChatFileTurn turn) {
        String answer = extract(result);
        if (turn == null || turn.disabled() || result.getOutputs() == null || result.getOutputs().size() < 2)
            return answer;
        // A deliberate ANSWER template takes precedence over internal END fields.
        if (result.getSteps() != null && result.getSteps().stream()
                .anyMatch(step -> step.getNodeType() == io.aigoodle.workflow.graph.NodeType.ANSWER)) return answer;
        var outputs = result.getOutputs();
        if (!(outputs.get("text") instanceof String || outputs.get("answer") instanceof String)) return answer;
        var attachments = new java.util.ArrayList<Object>();
        for (var field : outputs.entrySet()) {
            var item = field.getValue();
            if (item instanceof String html && !answer.contains(html)
                    && ("html".equalsIgnoreCase(field.getKey()) || field.getKey().toLowerCase(java.util.Locale.ROOT).endsWith(".html"))
                    && html.stripLeading().startsWith("<") && turn.project(html).contains("<agent-file data-ref-id="))
                answer += "\n\n" + html;
            if (item instanceof java.util.List<?> list) list.stream().filter(WorkflowAnswerExtractor::file).forEach(attachments::add);
            else if (file(item)) attachments.add(item);
        }
        if (attachments.isEmpty()) return answer;
        String files = io.aigoodle.common.util.JsonUtils.toJson(java.util.Map.of("files", attachments));
        // Check ownership before promoting any field to a chat attachment.
        return turn.envelope(files).equals(files) ? answer : answer + "\n\n" + files;
    }

    private static boolean file(Object value) {
        return value instanceof io.aigoodle.artifact.ArtifactFile
                || value instanceof java.util.Map<?, ?> map && map.get("artifactId") instanceof String
                        && map.get("kind") instanceof String;
    }
}
