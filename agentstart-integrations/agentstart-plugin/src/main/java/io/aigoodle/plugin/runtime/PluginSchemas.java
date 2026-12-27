package io.aigoodle.plugin.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.ConnectorException;
import io.aigoodle.plugin.Plugin;
import io.aigoodle.plugin.PluginManifest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Compile once at discovery; validate resolved values on every execution. */
final class PluginSchemas {
    private final SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private final Map<String, Schema> inputs = new LinkedHashMap<>();
    private final Map<String, Map<String, Schema>> internalInputs = new LinkedHashMap<>();
    private final Map<String, Schema> outputs = new LinkedHashMap<>();
    private final Schema configuration;
    private final Schema storedMedia = compile(
            """
            {"type":"object","required":["text","files"],"additionalProperties":false,"properties":{
              "text":{"type":"string"},"files":{"type":"array","minItems":1,"items":{
                "type":"object","required":["artifactId","kind","url"],"additionalProperties":false,"properties":{
                  "artifactId":{"type":"string","pattern":"^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$"},"kind":{"type":"string"},"url":{"type":"string"}
                }}}
            }}
            """);

    PluginSchemas(PluginManifest manifest) {
        this(manifest, List.of());
    }

    PluginSchemas(PluginManifest manifest, List<Plugin.InternalInput> internal) {
        configuration = compile(manifest.configurationSchema());
        manifest.actions().forEach(action -> {
            inputs.put(action.id(), compile(action.inputSchema()));
            outputs.put(action.id(), compile(action.outputSchema()));
        });
        for (var input : internal) {
            if (input.surface() == null || input.surface().isBlank() || !inputs.containsKey(input.actionId())
                    || input.schema() == null || input.schema().isBlank()
                    || internalInputs.computeIfAbsent(input.surface(), key -> new LinkedHashMap<>())
                            .putIfAbsent(input.actionId(), compile(input.schema())) != null)
                throw new IllegalArgumentException("Invalid internal plugin schema");
        }
    }

    void input(String action, Object value, Object surface) {
        var schemas = internalInputs.get(surface);
        if (schemas != null && schemas.containsKey(action)) validate(schemas.get(action), value, "input");
        else input(action, value);
    }

    void input(String action, Object value) {
        validate(inputs.get(action), value, "input");
    }

    void storedMedia(Object value) {
        validate(storedMedia, value, "stored media output");
    }

    void output(String action, Object value) {
        validate(outputs.get(action), value, "output");
    }

    void configuration(Map<String, Object> values, Map<String, Object> credentials) {
        var merged = new LinkedHashMap<>(values);
        merged.putAll(credentials);
        validate(configuration, merged, "configuration");
    }

    private Schema compile(String json) {
        if (json == null || json.isBlank()) return null;
        JsonNode schema = JsonUtils.readTree(json);
        checkReferences(schema);
        return registry.getSchema(json, InputFormat.JSON);
    }

    static void validatePreset(JsonNode field, Object value) {
        checkReferences(field);
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        validate(registry.getSchema(field.toString(), InputFormat.JSON), value, "workflow_default");
    }

    private static void checkReferences(JsonNode value) {
        if (value.isObject()) {
            value.fields().forEachRemaining(field -> {
                if ((field.getKey().equals("$ref") || field.getKey().equals("$dynamicRef"))
                        && (!field.getValue().isTextual()
                                || !field.getValue().asText().startsWith("#")))
                    throw new IllegalArgumentException(
                            "Plugin schemas only support references inside the same document");
                if (field.getKey().equals("$schema")
                        && !field.getValue().asText().equals("https://json-schema.org/draft/2020-12/schema"))
                    throw new IllegalArgumentException("Plugin schemas use JSON Schema draft 2020-12");
                checkReferences(field.getValue());
            });
        } else if (value.isArray()) value.forEach(PluginSchemas::checkReferences);
    }

    private static void validate(Schema schema, Object value, String boundary) {
        if (schema == null) return;
        var errors = schema.validate(JsonUtils.mapper().valueToTree(value).toString(), InputFormat.JSON);
        if (!errors.isEmpty()) {
            // Only rule names are safe: validator messages, paths and arguments can
            // contain submitted credential values or arbitrary property names.
            String rules = errors.stream()
                    .map(com.networknt.schema.Error::getKeyword)
                    .filter(java.util.Objects::nonNull)
                    .distinct()
                    .sorted()
                    .limit(5)
                    .collect(java.util.stream.Collectors.joining(", "));
            throw new ConnectorException(
                    "plugin_" + boundary + "_invalid",
                    "Plugin " + boundary + " does not match its JSON Schema (" + rules + ")");
        }
    }
}
