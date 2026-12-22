package io.aigoodle.evaluation.runner;

import static io.aigoodle.common.util.JsonUtils.mapper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.common.util.JsonUtils;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Per-item event sink. Workflow branches and model tool callbacks may arrive concurrently. */
final class TargetEvents {
    private static final Pattern SOURCE =
            Pattern.compile("\\[([a-zA-Z0-9_.:-]{1,128})/([a-zA-Z0-9_.:-]{1,128})/([a-zA-Z0-9_.:-]{1,128})\\]");
    private final ArrayNode attempts = mapper().createArrayNode();
    private final ArrayNode retrievals = mapper().createArrayNode();
    private boolean retrievalError;

    synchronized void attempt(String name, JsonNode args, String outcome, String nodeId) {
        attempts.addObject()
                .put("name", name)
                .put("nodeId", nodeId)
                .put("outcome", outcome)
                .set("arguments", args.deepCopy());
    }

    synchronized void markRetrievalError() {
        retrievalError = true;
    }

    /** SDK actions include calls blocked before reaching a tool. Match each dispatched call once,
     * retaining effective arguments (including presets) but reporting the original request order. */
    synchronized void recordActions(AgentResponse response) {
        for (var pending : response.getPendingApprovals()) {
            String json = pending.getDisplayInput() != null ? pending.getDisplayInput() : pending.getToolInput();
            var event = attempts.addObject().put("name", pending.getToolName()).put("outcome", "AWAITING_APPROVAL");
            addArguments(event, json);
        }
        var dispatched = new ArrayList<JsonNode>();
        attempts.forEach(dispatched::add);
        attempts.removeAll();
        for (var step : response.getSteps()) {
            if (step.getKind() != AgentStep.Kind.ACTION || step.getAction() == null) continue;
            var requested =
                    mapper().createObjectNode().put("name", step.getAction()).put("outcome", "NOT_EXECUTED");
            addArguments(requested, step.getActionInput());
            JsonNode match = null;
            for (var event : dispatched) {
                if (!step.getAction().equals(event.path("name").asText())) continue;
                if (match == null) match = event;
                if (event.path("arguments").equals(requested.path("arguments"))) {
                    match = event;
                    break;
                }
            }
            if (match != null) dispatched.remove(match);
            attempts.add(match == null ? requested : match);
        }
        attempts.addAll(dispatched);
    }

    private static void addArguments(ObjectNode event, String json) {
        if (json == null || json.isBlank()) return;
        try {
            var args = JsonUtils.readTree(json);
            if (args != null && args.isObject()) event.set("arguments", args);
        } catch (IllegalArgumentException ignored) {
            // An invalid argument stream still represents an attempted action.
        }
    }

    synchronized void retrieval(String nodeId, JsonNode query, JsonNode evidence, List<String> datasets, int topK) {
        var group = retrievals.addObject().put("nodeKey", nodeId).put("nodeId", nodeId);
        group.put("topK", topK).set("datasetIds", mapper().valueToTree(datasets));
        group.set("query", query);
        group.set("evidence", evidence);
        var ids = group.putArray("retrieved");
        for (JsonNode hit : evidence) ids.add(hit.path("segmentId").asText());
    }

    synchronized ObjectNode finish(ObjectNode result) {
        result.set("toolAttempts", attempts.deepCopy());
        result.set("retrievals", retrievals.deepCopy());
        if (retrievalError) result.put("retrievalError", "知识检索未完成");
        if (retrievals.size() == 1) {
            var group = retrievals.get(0);
            result.set("retrieved", group.path("retrieved").deepCopy());
            result.set("evidence", group.path("evidence").deepCopy());
        }
        // Only structured citations or the runtime's [dataset/document/segment] convention count.
        // Unknown citations stay visible as misses, never as hits from another document.
        Set<String> references = new LinkedHashSet<>();
        Set<String> ids = new LinkedHashSet<>();
        for (var group : retrievals)
            for (var hit : group.path("evidence")) {
                references.add(hit.path("datasetId").asText() + "/"
                        + hit.path("documentId").asText() + "/"
                        + hit.path("segmentId").asText());
            }
        var matcher = SOURCE.matcher(result.path("answer").asText(""));
        while (matcher.find()) {
            String source = matcher.group(1) + "/" + matcher.group(2) + "/" + matcher.group(3);
            ids.add(references.contains(source) ? matcher.group(3) : source);
        }
        for (var id : result.at("/outputs/citedSegmentIds"))
            if (id.isTextual() && !id.asText().isBlank()) ids.add(id.asText());
        result.set("citedSegmentIds", mapper().valueToTree(ids));
        return result;
    }
}
