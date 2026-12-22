package io.aigoodle.workflow.node.builtin;

import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.common.util.ArtifactMessages;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.engine.AgentNodeContract;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.node.NodeResult;
import java.util.*;

final class AgentOutputs {
    private AgentOutputs() {}

    /** Some connectors return a READY artifact ID and a separate preview URL. Keep only the managed reference. */
    private static Object artifactEnvelope(Object value, int depth) {
        if (depth > 4) return null;
        if (value instanceof String text) {
            if (text.length() > 2_000_000 || !text.stripLeading().startsWith("{")) return null;
            try {
                value = JsonUtils.parseMap(text);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        if (!(value instanceof Map<?, ?> map) || Boolean.FALSE.equals(map.get("success"))) return null;
        if (map.containsKey("data")) {
            var nested = artifactEnvelope(map.get("data"), depth + 1);
            if (nested != null) return nested;
        }
        if (!(map.get("files") instanceof List<?> files) || files.isEmpty()) return map;
        var managed = new ArrayList<Object>();
        for (Object item : files) {
            if (item instanceof Map<?, ?> file
                    && file.get("artifactId") instanceof String id
                    && id.matches("(?:[1-9][0-9]{0,18}|[a-f0-9]{64})")
                    && file.get("kind") instanceof String kind
                    && "READY".equals(file.get("status"))) {
                managed.add(Map.of("artifactId", id, "kind", kind, "url", "/agent-start/artifacts/" + id + "/content"));
            } else managed.add(item);
        }
        return Map.of("files", managed);
    }

    static NodeResult complete(NodeDef node, NodeResult output, AgentResponse response) {
        var files = new LinkedHashMap<Object, Object>();
        for (var step : response.getSteps()) {
            var compact = ArtifactMessages.compact(artifactEnvelope(step.getObservation(), 0));
            if (compact != null && compact.get("files") instanceof List<?> items)
                for (Object item : items)
                    if (item instanceof Map<?, ?> file) files.putIfAbsent(file.get("artifactId"), file);
        }
        output.output("files", List.copyOf(files.values()));
        if (!files.isEmpty()) output.output("file", files.values().iterator().next());
        String text = response.getText();
        boolean strict = Boolean.TRUE.equals(node.get("structOutputEnabled"));
        if (strict
                || (text != null
                        && (text.stripLeading().startsWith("{")
                                || text.stripLeading().startsWith("[")))) {
            try {
                Object value = JsonUtils.mapper()
                        .readerFor(Object.class)
                        .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readValue(text);
                if (strict
                        && !AgentNodeContract.schema(node)
                                .validate(text, com.networknt.schema.InputFormat.JSON)
                                .isEmpty()) throw new IllegalArgumentException("schema mismatch");
                if (value instanceof Map || value instanceof List)
                    output.output("struct", value).output("json", value);
            } catch (Exception invalid) {
                if (strict)
                    return NodeResult.permanentFailure(
                                    "AGENT_INVALID_OUTPUT", "Agent answer does not match output schema")
                            .usage(output.getTokenCount(), null);
            }
        }
        return output;
    }
}
