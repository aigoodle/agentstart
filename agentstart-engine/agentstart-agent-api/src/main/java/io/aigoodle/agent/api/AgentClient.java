package io.aigoodle.agent.api;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 业务入口按租户和应用调用 Agent。实现负责鉴权、选择版本、绑定输入并交给运行时。
 * 需要直接执行已解析定义的编排器可使用 {@link io.aigoodle.agent.runtime.AgentRuntime}。
 */
public interface AgentClient {
    /** 请求绑定完成后，流式事件和最终结果使用同一份定义，避免发布切换导致版本漂移。 */
    interface PreparedAgent {
        AgentRequest request();

        AgentResponse run(Consumer<AgentStep> steps, Consumer<String> tokens);
    }

    Map<String, Object> invocationConfig(String tenantId, String appId, boolean debug, String entry);

    /** debug 仅供已获授权的预览入口使用。 */
    PreparedAgent prepare(String tenantId, String appId, String versionId, boolean debug, AgentRequest request);

    /** versionId 为空时解析当前已发布版本。两个回调均可为空。 */
    default AgentResponse runPublished(
            String tenantId,
            String appId,
            String versionId,
            AgentRequest request,
            Consumer<AgentStep> steps,
            Consumer<String> tokens) {
        return prepare(tenantId, appId, versionId, false, request).run(steps, tokens);
    }

    default AgentResponse previewDraft(
            String tenantId, String appId, AgentRequest request, Consumer<AgentStep> steps, Consumer<String> tokens) {
        return prepare(tenantId, appId, null, true, request).run(steps, tokens);
    }

    /** 委派调用没有独立审批通道，实现必须拒绝需要人工审批的目标。 */
    AgentResponse runDelegated(String tenantId, String appId, AgentRequest request);

    List<AgentMessage> history(String tenantId, String appId, String conversationId, int max);
}
