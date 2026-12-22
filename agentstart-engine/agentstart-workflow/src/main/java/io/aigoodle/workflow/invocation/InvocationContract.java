package io.aigoodle.workflow.invocation;

import com.fasterxml.jackson.databind.SerializationFeature;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.WorkflowGraph;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** One snapshot's START contract. Resource checks belong to the caller's tenant/identity context. */
public final class InvocationContract {
    public record Candidate(String field, String key, String type, Map<String, Object> ref, List<NodeDef> nodes) {}

    private static final Set<String> RESERVED = Set.of(
            "query", "user_id", "tenant_id", "conversation_id", "app_id", "workflow_id", "run_id",
            "workflow_run_id", "dialogue_count", "files",
            "trigger", "triggers", "trigger_type", "message", "sys", "var", "data", "parameters", "version",
            "businessId", "skills", "tools", "attachments", "display", "entry", "configRevision",
            "constructor", "prototype", "toString", "toLocaleString", "valueOf", "hasOwnProperty",
            "isPrototypeOf", "propertyIsEnumerable");
    private static final InvocationContract LEGACY = new InvocationContract(false, List.of(), Set.of());
    private final boolean configured;
    private final List<InvocationField> fields;
    private final Set<String> declared;
    private final List<Candidate> candidates;

    private InvocationContract(boolean configured, List<InvocationField> fields, Set<String> declared) {
        this.configured = configured;
        this.fields = fields;
        this.declared = declared;
        this.candidates = fields.stream().flatMap(field -> field.candidates().stream()).toList();
    }

    public static InvocationContract from(WorkflowGraph graph) {
        NodeDef start = graph.startNode();
        var consumers = ModelBindings.collect(graph, start);
        if (start.getData() == null || !start.getData().containsKey("invocation")) {
            if (!consumers.isEmpty()) throw invalid("使用模型变量时需启用开始节点的调用参数");
            return LEGACY;
        }
        var invocation = object(start.get("invocation"), "invocation");
        if (!InvocationField.equal(1, invocation.get("version"))) throw invalid("不支持的调用参数版本");
        var policies = object(invocation.getOrDefault("modelPolicies", Map.of()), "modelPolicies");
        Object variables = start.getData().getOrDefault("variables", List.of());
        if (!(variables instanceof List<?> list)) throw invalid("开始节点 variables 应为数组");
        var fields = new ArrayList<InvocationField>();
        var ids = new HashSet<String>();
        var names = new HashSet<String>();
        for (Object raw : list) {
            var variable = object(raw, "开始节点变量");
            String name = text(variable.get("name"), "开始节点变量名");
            if (!names.add(name)) throw invalid("重复的开始节点变量 " + name);
            Object rawId = variable.get("id");
            String id = rawId instanceof String || rawId instanceof Number ? rawId.toString() : "";
            if (!id.isBlank() && !ids.add(id)) throw invalid("重复的开始节点变量 ID " + id);
            var ui = object(variable.getOrDefault("ui", Map.of()), name + " 的 ui");
            if (!(ui.getOrDefault("exposed", false) instanceof Boolean exposed)) throw invalid(name + " 的公开设置无效");
            if (!exposed) continue;
            if (!name.matches("[A-Za-z][A-Za-z0-9_]*") || RESERVED.contains(name))
                throw invalid(name + " 是保留名称或无效的变量名");
            if ("model".equals(ui.get("control")) && id.isBlank()) throw invalid(name + " 的模型字段缺少 ID");
            fields.add(InvocationField.parse(name, variable, ui, policies.get(id), consumers.getOrDefault(name, List.of())));
            consumers.remove(name);
        }
        if (!consumers.isEmpty()) throw invalid("引用了未公开或不存在的模型变量 " + consumers.keySet().iterator().next());
        fields.sort(Comparator.comparingInt(InvocationField::order));
        names.removeIf(name -> name.startsWith("_") || RESERVED.contains(name));
        return new InvocationContract(true, List.copyOf(fields), Set.copyOf(names));
    }

    public boolean configured() {
        return configured;
    }

    public List<Candidate> candidates() {
        return candidates;
    }

    public Map<String, Object> config(String version, String entry, Predicate<Candidate> available) {
        if (!configured) return Map.of("mode", "legacy");
        var publicFields = project(available);
        return Map.of("mode", "configured", "schemaVersion", 1, "fields", publicFields,
                "revision", revision(version, entry, publicFields));
    }

    public Map<String, Object> normalize(Map<String, Object> inputs, String version, Predicate<Candidate> available) {
        return normalize(inputs, version, (candidate, entry) -> available.test(candidate));
    }

    Map<String, Object> normalize(Map<String, Object> inputs, String version,
            java.util.function.BiPredicate<Candidate, String> available) {
        if (!configured) return inputs == null ? Map.of() : inputs;
        var values = new InvocationInputs(inputs, declared);
        var entry = values.entry();
        var publicFields = project(candidate -> available.test(candidate, entry));
        String revision = revision(version, entry, publicFields);
        values.checkRevision(revision);
        for (int i = 0; i < fields.size(); i++) values.apply(fields.get(i), publicFields.get(i));
        return values.result();
    }

    /** Bind after normalization, before persisting the run or submitting its first task. */
    public WorkflowGraph bind(WorkflowGraph graph, Map<String, Object> normalized) {
        return configured ? ModelBindings.bind(graph, candidates, normalized) : graph;
    }

    private List<Map<String, Object>> project(Predicate<Candidate> available) {
        return fields.stream().map(field -> field.project(available)).toList();
    }

    private String revision(String version, String entry, List<Map<String, Object>> publicFields) {
        // The draft id may be stable. Include locators in the digest so a remapped key invalidates old selections.
        var source = Map.of("version", version == null ? "" : version, "entry", entry == null ? "" : entry,
                "fields", publicFields, "refs", candidates.stream().map(Candidate::ref).toList());
        try {
            byte[] canonical = JsonUtils.mapper().writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsBytes(source);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (java.security.NoSuchAlgorithmException | java.io.IOException e) {
            throw new IllegalStateException("Unable to fingerprint workflow inputs", e);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object raw, String name) {
        if (raw instanceof Map<?, ?> map && map.keySet().stream().allMatch(String.class::isInstance))
            return (Map<String, Object>) map;
        throw invalid(name + " 必须为对象");
    }

    static String text(Object raw, String name) {
        if (raw instanceof String value && !value.isBlank()) return value;
        throw invalid(name + " 必须为非空文本");
    }

    static PlatformException invalid(String message) {
        return new PlatformException("invalid_invocation_config", message, null);
    }

    static PlatformException parameter(String field, String reason) {
        return new PlatformException("invalid_parameter", field + " " + reason, null);
    }
}
