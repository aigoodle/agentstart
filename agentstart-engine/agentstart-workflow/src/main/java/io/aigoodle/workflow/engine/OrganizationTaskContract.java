package io.aigoodle.workflow.engine;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.variable.VariablePool;
import io.aigoodle.workflow.variable.VariableResolver;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Configuration and typed hand-off boundary for an internal, tenant-scoped task. */
public final class OrganizationTaskContract {
    private OrganizationTaskContract() {}

    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final Pattern REFERENCE = Pattern.compile("\\{\\{#\\s*([a-zA-Z0-9_\\-.\\[\\]]+)\\s*#}}");
    public static final List<String> OUTPUTS = List.of(
            "workItemId", "outcome", "assigneeUserId", "executedBy", "reviewedBy", "result", "artifactRefs", "reason");

    public static boolean contains(WorkflowGraph graph) {
        return graph.getNodes().stream().anyMatch(n -> n.getType() == NodeType.ORG_TASK);
    }

    public static void validate(NodeDef node) {
        require(
                text(node.getId())
                        && !Set.of("sys", "var").contains(node.getId())
                        && node.getId().length() <= 128,
                "无效的组织任务节点标识");
        require(text(node.get("title")) && text(node.get("taskType")), "请填写组织任务标题和任务类型");
        require(
                node.getString("title").length() <= 200
                        && node.getString("taskType").length() <= 96
                        && !VariableResolver.hasReferences(node.getString("taskType")),
                "任务标题过长或任务类型无效");
        require(node.get("assignment") instanceof Map<?, ?>, "请配置指派范围");
        var assignment = (Map<?, ?>) node.get("assignment");
        switch (String.valueOf(assignment.get("mode"))) {
            case "USER" -> require(text(assignment.get("userId")), "请选择责任人");
            case "ROLE" -> require(text(assignment.get("roleId")), "请选择角色");
            case "DEPARTMENT_LEADER", "SMART" -> {}
            default -> throw invalid("不支持的指派方式");
        }
        for (String key : List.of("roleId", "departmentId")) {
            if (assignment.get(key) != null)
                require(
                        assignment.get(key) instanceof String id
                                && id.length() <= 128
                                && !VariableResolver.hasReferences(id),
                        "部门和角色需使用静态标识");
        }
        require(assignment.get("useLlm") == null || assignment.get("useLlm") instanceof Boolean, "模型辅助应为布尔值");
        if (assignment.get("skills") != null)
            require(
                    assignment.get("skills") instanceof List<?> skills
                            && skills.stream().allMatch(OrganizationTaskContract::text),
                    "技能应为非空字符串列表");
        require(
                node.get("execution") instanceof Map<?, ?> mode
                        && Set.of("HUMAN_ONLY", "DRAFT_CONFIRM", "AUTO_LIMITED")
                                .contains(String.valueOf(mode.get("mode"))),
                "请选择任务执行模式");
        require(node.get("inputs") == null || node.get("inputs") instanceof Map<?, ?>, "任务输入必须是对象");
        require(
                node.get("delivery") == null
                        || node.get("delivery") instanceof Map<?, ?> delivery
                                && (delivery.get("conversationId") == null
                                        || delivery.get("conversationId") instanceof String),
                "请使用群聊标识或上游变量配置投递");
        for (String key : List.of("timeoutSeconds", "remindAfterSeconds", "escalateAfterSeconds")) {
            var value = node.get(key);
            if (value != null)
                require(
                        value instanceof Number n && n.doubleValue() == n.intValue() && n.intValue() <= 315360000,
                        "时限必须为十年以内的整数秒");
        }
        int timeout = node.getInt("timeoutSeconds", -1);
        int reminder = node.getInt("remindAfterSeconds", 0);
        int escalation = node.getInt("escalateAfterSeconds", 0);
        require(
                timeout > 0
                        && reminder >= 0
                        && escalation >= 0
                        && reminder < timeout
                        && escalation < timeout
                        && (escalation == 0 || escalation > reminder),
                "请按先后顺序配置提醒、升级和截止时间");
        if (escalation > 0) require("DEPARTMENT_LEADER".equals(node.get("onEscalation")), "升级对象应为部门主管");
        schema(node.get("resultSchema"));
    }

    private static Schema schema(Object raw) {
        require(raw instanceof Map<?, ?> map && "object".equals(map.get("type")), "请为交付结果配置对象 JSON Schema");
        localSchema(raw);
        try {
            return SCHEMAS.getSchema(JsonUtils.toJson(raw), InputFormat.JSON);
        } catch (RuntimeException invalidSchema) {
            throw invalid("交付结果的 JSON Schema 无效");
        }
    }

    public static void validateResult(Map<String, Object> resultSchema, Map<String, Object> result) {
        require(
                result != null
                        && schema(resultSchema)
                                .validate(JsonUtils.toJson(result), InputFormat.JSON)
                                .isEmpty(),
                "任务交付结果不符合节点定义");
    }

    private static void localSchema(Object value) {
        if (value instanceof Map<?, ?> map)
            map.forEach((key, item) -> {
                require(
                        !Set.of("$ref", "$dynamicRef", "$recursiveRef", "$id", "$schema")
                                .contains(key),
                        "仅支持内联 Schema");
                localSchema(item);
            });
        if (value instanceof List<?> items) items.forEach(OrganizationTaskContract::localSchema);
    }

    /** The assigned service already authenticated and CAS-checked the task and its current revision. */
    public static Map<String, Object> completion(NodeDef node, String workItemId, Map<String, Object> payload) {
        require(payload != null && OUTPUTS.containsAll(payload.keySet()), "任务回传字段超出约定");
        require(text(payload.get("assigneeUserId")), "缺少责任人");
        boolean rejected = "REJECTED".equals(payload.get("outcome"));
        if (rejected) {
            require(text(payload.get("reason")), "拒绝时请填写原因");
        } else {
            require("SUBMITTED".equals(payload.get("outcome")), "不支持的任务结果");
            Object result = payload.get("result");
            require(
                    result instanceof Map<?, ?>
                            && schema(node.get("resultSchema"))
                                    .validate(JsonUtils.toJson(result), InputFormat.JSON)
                                    .isEmpty(),
                    "任务交付结果不符合节点定义");
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        payload.forEach((key, item) -> {
            if (item != null && !(rejected && ("result".equals(key) || "artifactRefs".equals(key))))
                clean.put(key, item);
        });
        clean.put("workItemId", workItemId);
        return clean;
    }

    /** Render only designated fields. Authorization and execution policy are never interpolated. */
    public static Map<String, Object> render(NodeDef node, VariablePool pool) {
        Map<String, Object> data = new LinkedHashMap<>(node.getData());
        data.put("title", VariableResolver.render(node.getString("title"), pool));
        data.put("inputs", resolve(data.getOrDefault("inputs", Map.of()), pool));
        for (var entry :
                Map.of("assignment", "userId", "delivery", "conversationId").entrySet()) {
            if (data.get(entry.getKey()) instanceof Map<?, ?> values
                    && values.get(entry.getValue()) instanceof String ref) {
                var copy = new LinkedHashMap<Object, Object>(values);
                copy.put(entry.getValue(), VariableResolver.render(ref, pool));
                data.put(entry.getKey(), copy);
            }
        }
        return data;
    }

    private static Object resolve(Object raw, VariablePool pool) {
        if (raw instanceof String text) {
            var matcher = REFERENCE.matcher(text);
            return matcher.matches() ? pool.get(matcher.group(1)) : VariableResolver.render(text, pool);
        }
        if (raw instanceof List<?> list)
            return list.stream().map(v -> resolve(v, pool)).toList();
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            map.forEach((key, item) -> resolved.put(String.valueOf(key), resolve(item, pool)));
            return resolved;
        }
        return raw;
    }

    private static boolean text(Object value) {
        return value instanceof String text && !text.isBlank();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw invalid(message);
    }

    private static PlatformException invalid(String message) {
        return new PlatformException("invalid_organization_task", message, null);
    }
}
