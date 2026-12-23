package io.aigoodle.tool.execution;

import java.util.Map;

/** 由宿主提供的可信执行身份。业务工具只读取上下文，禁止将调用参数当作租户或权限依据。 */
public record ToolExecutionContext(
        String executionId, String tenantId, String ownerId, String conversationId, Map<String, Object> metadata) {

    public ToolExecutionContext {
        tenantId = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    /** 诊断信息不包含可能携带授权令牌的元数据。 */
    @Override
    public String toString() {
        return "ToolExecutionContext[executionId=" + executionId + ", tenantId=" + tenantId + ", ownerId=" + ownerId
                + ", conversationId=" + conversationId + "]";
    }

    public static ToolExecutionContext anonymous() {
        return new ToolExecutionContext(null, "default", null, null, Map.of());
    }
}
