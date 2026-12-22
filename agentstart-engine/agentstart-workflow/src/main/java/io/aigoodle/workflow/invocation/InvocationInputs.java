package io.aigoodle.workflow.invocation;

import io.aigoodle.common.exception.PlatformException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.aigoodle.workflow.invocation.InvocationContract.parameter;

/** Merges chat data and direct-run inputs without letting one spelling bypass another's checks. */
final class InvocationInputs {
    private static final Set<String> BUSINESS = Set.of(
            "prompt", "generationMode", "mode", "pageId", "attachments", "referenceRoles",
            "imageSettingsExplicit", "firstFrameId");
    private static final Set<String> ENVELOPE = Set.of(
            "query", "version", "businessId", "entry", "configRevision", "skills", "tools", "display", "attachments");
    // These come from the calling adapter, never from data.parameters or a nested data object.
    private static final Set<String> CONTEXT = Set.of(
            "conversation_id", "triggers", "trigger", "trigger_type", "message", "_channel_conversation",
            "_conversation_sender_id", "_personal_memory_verified", "_chat_history_managed", "__dify_user");
    private final Map<String, Object> inputs = new LinkedHashMap<>();
    private final Map<String, Object> parameters = new LinkedHashMap<>();
    private final Set<String> declared;
    private final List<Object> tags = new ArrayList<>();
    private final Set<String> labels = new HashSet<>();

    InvocationInputs(Map<String, Object> raw, Set<String> declared) {
        this.declared = declared;
        if (raw != null) {
            merge(raw, true);
            if (raw.containsKey("data")) merge(map(raw.get("data"), "data"), false);
        }
        for (String key : declared) {
            if (parameters.containsKey(key)) put(inputs, key, parameters.get(key));
        }
    }

    private void merge(Map<String, Object> source, boolean outer) {
        source.forEach((key, value) -> {
            if ("parameters".equals(key)) {
                map(value, key).forEach((name, item) -> {
                    if (declared.contains(name) || BUSINESS.contains(name)) put(parameters, name, item);
                });
            } else if (ENVELOPE.contains(key) || declared.contains(key) || BUSINESS.contains(key)
                    || outer && CONTEXT.contains(key)) put(inputs, key, value);
        });
    }

    private static Map<String, Object> map(Object raw, String field) {
        if (!(raw instanceof Map<?, ?> values) || !values.keySet().stream().allMatch(String.class::isInstance))
            throw parameter(field, "必须为对象");
        var result = new LinkedHashMap<String, Object>();
        values.forEach((k, v) -> result.put((String) k, v));
        return result;
    }

    private static void put(Map<String, Object> target, String key, Object value) {
        if (target.containsKey(key) && !InvocationField.equal(value, target.get(key)))
            throw parameter(key, "存在冲突的输入值");
        target.put(key, value);
    }

    String entry() {
        if (!(inputs.getOrDefault("entry", "") instanceof String entry)) throw parameter("entry", "必须为文本");
        return entry;
    }

    void checkRevision(String revision) {
        if (inputs.containsKey("configRevision") && !revision.equals(inputs.get("configRevision")))
            throw new PlatformException("config_changed", "应用配置已更新，请刷新参数后重新确认", null);
        inputs.put("configRevision", revision);
    }

    void apply(InvocationField field, Map<String, Object> projection) {
        String name = field.name();
        var schema = field.schema();
        String label = (String) schema.get("label");
        labels.add(label);
        if (!inputs.containsKey(name) && !schema.containsKey("defaultValue")) {
            if (Boolean.TRUE.equals(schema.get("required"))) throw parameter(name, "为必填项");
            return;
        }
        Object value = inputs.getOrDefault(name, schema.get("defaultValue"));
        field.validate(value, projection);
        inputs.put(name, value);
        parameters.put(name, value);
        String display = InvocationField.options(projection).stream()
                .filter(option -> InvocationField.equal(option.get("value"), value))
                .map(option -> (String) option.get("label"))
                .findFirst().orElse(value instanceof Boolean flag ? (flag ? "开启" : "关闭") : String.valueOf(value));
        tags.add(Map.of("label", label, "kind", "parameter", "value", display));
    }

    Map<String, Object> result() {
        inputs.put("parameters", parameters);
        if (inputs.remove("display") instanceof Map<?, ?> display && display.get("tags") instanceof List<?> previous) {
            for (var tag : previous) {
                if (tag instanceof Map<?, ?> data && data.get("label") instanceof String label
                        && !labels.contains(label)) tags.add(data);
            }
        }
        if (!tags.isEmpty()) inputs.put("display", Map.of("tags", tags));
        return inputs;
    }
}
