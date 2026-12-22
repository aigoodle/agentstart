package io.aigoodle.workflow.invocation;

import io.aigoodle.workflow.graph.NodeDef;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static io.aigoodle.workflow.invocation.InvocationContract.*;

/** A validated, public START field. The projection deliberately contains no model locators. */
record InvocationField(String name, int order, Map<String, Object> schema, List<Candidate> candidates) {
    static InvocationField parse(String name, Map<String, Object> variable, Map<String, Object> ui,
            Object policy, List<NodeDef> consumers) {
        String type = text(variable.get("type"), name + " 的类型").toLowerCase(Locale.ROOT);
        String control = text(ui.get("control"), name + " 的控件");
        boolean compatible = switch (control) {
            case "text", "model" -> type.equals("string");
            case "switch" -> type.equals("boolean");
            case "number" -> type.equals("number");
            case "select" -> type.equals("number") || type.equals("string");
            default -> false;
        };
        if (!compatible) throw invalid(name + " 的控件和类型不匹配");
        Object placement = ui.getOrDefault("placement", "toolbar");
        if (!"toolbar".equals(placement) && !"more".equals(placement)) throw invalid(name + " 的显示位置无效");
        if (!(variable.getOrDefault("required", false) instanceof Boolean required))
            throw invalid(name + " 的必填设置必须为布尔值");
        int order = integer(ui.getOrDefault("order", 0), name + " 的排序");
        var schema = new LinkedHashMap<String, Object>();
        schema.put("name", name);
        schema.put("type", type);
        schema.put("label", text(variable.getOrDefault("label", name), name + " 的显示名称"));
        if (variable.get("description") instanceof String description) schema.put("description", description);
        schema.put("required", required);
        schema.put("control", control);
        schema.put("placement", placement);
        schema.put("order", order);
        for (String key : List.of("min", "max")) {
            if (variable.get(key) == null) continue;
            if (!"number".equals(type) || !finite(variable.get(key))) throw invalid(name + " 的数值范围无效");
            schema.put(key, variable.get(key));
        }
        if (schema.containsKey("min") && schema.containsKey("max")
                && decimal(schema.get("min")).compareTo(decimal(schema.get("max"))) > 0)
            throw invalid(name + " 的最小值不能大于最大值");
        if (variable.get("maxLength") != null) {
            int length = integer(variable.get("maxLength"), name + " 的最大长度");
            if (!"string".equals(type) || length <= 0) throw invalid(name + " 的最大长度无效");
            schema.put("maxLength", length);
        }
        var candidates = new ArrayList<Candidate>();
        boolean model = control.equals("model");
        if (model) {
            String modelType = text(variable.get("modelType"), name + " 的模型类型");
            if (consumers.isEmpty()) throw invalid(name + " 尚未绑定模型节点");
            for (NodeDef node : consumers) {
                if (!ModelBindings.type(node).equals(modelType))
                    throw invalid(name + " 与节点 " + node.getId() + " 的模型类型不匹配");
            }
            schema.put("modelType", modelType);
        } else if (!consumers.isEmpty()) throw invalid(name + " 不是模型变量");

        if (model || control.equals("select")) {
            Object source = model ? policy : variable.get("options");
            if (!(source instanceof List<?> options) || options.isEmpty()) throw invalid(name + " 至少需要一个选项");
            var exposed = new ArrayList<Map<String, Object>>();
            var unique = new HashSet<Object>();
            for (Object raw : options) {
                var option = object(raw, name + " 的选项");
                String label = text(option.get("label"), name + " 的选项名称");
                Object value = option.get(model ? "key" : "value");
                if (problem(schema, value) != null || value instanceof String s && s.isBlank())
                    throw invalid(name + " 的选项值无效");
                if (!unique.add(value instanceof Number ? decimal(value).stripTrailingZeros() : value))
                    throw invalid(name + " 的选项值重复");
                if (model) {
                    String key = (String) value;
                    if (!key.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]*")) throw invalid(name + " 的模型选项键无效");
                    candidates.add(new Candidate(name, key, (String) schema.get("modelType"),
                            reference(option.get("ref"), name), List.copyOf(consumers)));
                }
                exposed.add(Map.of("label", label, "value", value));
            }
            schema.put("options", List.copyOf(exposed));
        }
        if (variable.get("defaultValue") != null) {
            Object value = variable.get("defaultValue");
            String problem = problem(schema, value);
            if (problem != null) throw invalid(name + " 的默认值" + problem);
            schema.put("defaultValue", value);
        } else if (model && !required) throw invalid(name + " 是可选模型，需指定默认项");
        return new InvocationField(name, order, Map.copyOf(schema), List.copyOf(candidates));
    }

    private static Map<String, Object> reference(Object value, String name) {
        var reference = object(value, name + " 的模型引用");
        if (!reference.keySet().equals(Set.of("modelId"))
                && !reference.keySet().equals(Set.of("providerName", "modelName")))
            throw invalid(name + " 只允许引用模型 ID 或供应商与模型名称");
        reference.forEach((key, raw) -> {
            String part = text(raw, name + " 的模型引用");
            if (!part.equals(part.trim()) || part.contains("::") || part.contains("{") || part.contains("}")
                    || part.chars().anyMatch(Character::isISOControl))
                throw invalid(name + " 的模型引用无效");
        });
        return Map.copyOf(reference);
    }

    Map<String, Object> project(Predicate<Candidate> available) {
        if (candidates.isEmpty()) return schema;
        var allowed = new HashSet<String>();
        for (var candidate : candidates) if (available.test(candidate)) allowed.add(candidate.key());
        var result = new LinkedHashMap<>(schema);
        result.put("options", options(schema).stream().filter(o -> allowed.contains(o.get("value"))).toList());
        if (!allowed.contains(result.get("defaultValue"))) {
            result.remove("defaultValue");
            result.put("required", true);
        }
        return result;
    }

    void validate(Object value, Map<String, Object> projection) {
        String problem = problem(schema, value);
        if (problem != null) throw parameter(name, problem);
        if (!candidates.isEmpty() && options(projection).stream().noneMatch(o -> value.equals(o.get("value"))))
            throw new io.aigoodle.common.exception.PlatformException(
                    "model_unavailable", name + " 的模型已不可用，请重新选择", null);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> options(Map<String, Object> field) {
        return (List<Map<String, Object>>) field.getOrDefault("options", List.of());
    }

    private static String problem(Map<String, Object> field, Object value) {
        switch ((String) field.get("type")) {
            case "string" -> {
                if (!(value instanceof String text)) return "必须为文本";
                if (Boolean.TRUE.equals(field.get("required")) && text.isBlank()) return "不能为空";
                // Match maxlength in the editor and chat controls, which uses UTF-16 code units.
                if (field.get("maxLength") instanceof Integer max && text.length() > max)
                    return "超过最大长度";
            }
            case "number" -> {
                if (!finite(value)) return "必须为数字";
                if (field.containsKey("min") && decimal(value).compareTo(decimal(field.get("min"))) < 0
                        || field.containsKey("max") && decimal(value).compareTo(decimal(field.get("max"))) > 0)
                    return "超出允许范围";
            }
            case "boolean" -> { if (!(value instanceof Boolean)) return "必须为布尔值"; }
        }
        if (field.containsKey("options") && options(field).stream().noneMatch(o -> equal(o.get("value"), value)))
            return "不在允许的选项中";
        return null;
    }

    static boolean equal(Object a, Object b) {
        return finite(a) && finite(b) ? decimal(a).compareTo(decimal(b)) == 0 : java.util.Objects.equals(a, b);
    }

    private static int integer(Object value, String key) {
        if (finite(value) && ((Number) value).intValue() == ((Number) value).doubleValue())
            return ((Number) value).intValue();
        throw invalid(key + " 必须为整数");
    }

    private static boolean finite(Object value) {
        return value instanceof Number number && Double.isFinite(number.doubleValue());
    }

    private static BigDecimal decimal(Object value) {
        return new BigDecimal(value.toString());
    }
}
