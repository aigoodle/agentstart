package io.aigoodle.workflow.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.common.util.JsonUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds the durable input/output contract stored in {@code goodle_workflows.output}. */
final class WorkflowContractExtractor {

    private WorkflowContractExtractor() {}

    static String extract(JsonNode graph) {
        Map<String, Object> contract = new LinkedHashMap<>();
        List<Object> inputs = new ArrayList<>();
        List<Object> workflowOutputs = new ArrayList<>();
        List<Map<String, Object>> nodeOutputs = new ArrayList<>();
        JsonNode nodes = graph == null ? null : graph.path("nodes");
        if (nodes != null && nodes.isArray()) {
            for (JsonNode node : nodes) {
                String type = node.path("type").asText("").toUpperCase();
                JsonNode data = node.path("data");
                if ("START".equals(type)) addInputs(inputs, data);
                JsonNode outputs = data.path("output");
                if (!outputs.isArray()) outputs = data.path("outputs");
                if ("ORG_TASK".equals(type)) {
                    outputs = JsonUtils.mapper()
                            .valueToTree(io.aigoodle.workflow.engine.OrganizationTaskContract.OUTPUTS.stream()
                                    .map(name -> Map.of("name", name, "type", switch (name) {
                                        case "result" -> "object";
                                        case "artifactRefs" -> "array";
                                        default -> "string";
                                    }))
                                    .toList());
                }
                if ("AGENT".equals(type)) {
                    outputs = JsonUtils.mapper()
                            .valueToTree(io.aigoodle.workflow.engine.AgentNodeContract.OUTPUTS.stream()
                                    .map(name -> Map.of(
                                            "name",
                                            name,
                                            "type",
                                            switch (name) {
                                                case "files", "steps" -> "array";
                                                case "file" -> "file";
                                                case "usage" -> "object";
                                                case "struct", "json" -> data.path("structOutput")
                                                        .path("type")
                                                        .asText("object");
                                                default -> "string";
                                            }))
                                    .toList());
                }
                if ("END".equals(type)) addAll(workflowOutputs, outputs);
                JsonNode structuredOutput = data.path("structOutput");
                boolean hasOutputs = outputs.isArray() && !outputs.isEmpty();
                boolean hasStructuredOutput = structuredOutput.isObject() && !structuredOutput.isEmpty();
                if (hasOutputs || hasStructuredOutput) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("nodeId", node.path("id").asText());
                    item.put("nodeType", type);
                    item.put("outputs", hasOutputs ? JsonUtils.mapper().convertValue(outputs, List.class) : List.of());
                    if (hasStructuredOutput) {
                        item.put("structuredOutput", JsonUtils.mapper().convertValue(structuredOutput, Map.class));
                    }
                    nodeOutputs.add(item);
                }
            }
        }
        contract.put("inputs", inputs);
        contract.put("outputs", workflowOutputs);
        contract.put("nodeOutputs", nodeOutputs);
        return JsonUtils.toJson(contract);
    }

    // Scheduler prompts and the workflow picker also read this projection. Never copy model
    // locators, arbitrary editor metadata or non-public defaults into their input definitions.
    private static void addInputs(List<Object> target, JsonNode start) {
        var variables = start.path("variables");
        if (!start.has("invocation")) {
            addAll(target, variables);
            return;
        }
        if (!variables.isArray()) return;
        for (var field : variables) {
            var item = new LinkedHashMap<String, Object>();
            for (String key : List.of("name", "type", "label", "description", "required"))
                copyScalar(field, key, item);
            if (field.path("ui").path("exposed").asBoolean(false)) {
                for (String key : List.of("defaultValue", "min", "max", "maxLength", "modelType"))
                    copyScalar(field, key, item);
                boolean model = "model".equals(field.path("ui").path("control").asText());
                var choices = model
                        ? start.path("invocation").path("modelPolicies").path(field.path("id").asText())
                        : field.path("options");
                if (choices.isArray()) {
                    var options = new ArrayList<Map<String, Object>>();
                    for (var choice : choices) {
                        var value = choice.path(model ? "key" : "value");
                        if (value.isValueNode() && !value.isNull() && choice.path("label").isTextual())
                            options.add(Map.of("label", choice.path("label").asText(),
                                    "value", JsonUtils.mapper().convertValue(value, Object.class)));
                    }
                    item.put("options", options);
                }
            }
            target.add(item);
        }
    }

    private static void copyScalar(JsonNode field, String key, Map<String, Object> item) {
        var value = field.path(key);
        if (value.isValueNode() && !value.isNull()) item.put(key, JsonUtils.mapper().convertValue(value, Object.class));
    }

    private static void addAll(List<Object> target, JsonNode values) {
        if (values != null && values.isArray()) {
            values.forEach(value -> target.add(JsonUtils.mapper().convertValue(value, Object.class)));
        }
    }
}
