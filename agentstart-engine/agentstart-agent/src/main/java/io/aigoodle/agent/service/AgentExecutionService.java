package io.aigoodle.agent.service;

import io.aigoodle.agent.api.AgentClient;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentMessage;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.common.exception.PlatformException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 统一校验租户和应用归属，处理版本和表单绑定。业务接入层仅需依赖 AgentClient。 */
public final class AgentExecutionService implements AgentClient {
    private final AgentService drafts;
    private final AgentVersionService versions;
    private final AgentRuntimeRegistry runtimes;
    private AgentInvocationSupport invocation;

    public AgentExecutionService(AgentService drafts, AgentVersionService versions, AgentRuntimeRegistry runtimes) {
        this.drafts = drafts;
        this.versions = versions;
        this.runtimes = runtimes;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setInvocationSupport(AgentInvocationSupport support) {
        this.invocation = support;
    }

    /** 先绑定一次版本和输入，流式消费阶段复用相同的定义与请求。 */
    public final class PreparedAgent implements AgentClient.PreparedAgent {
        private final AgentDefinition definition;
        private final AgentRequest request;

        private PreparedAgent(AgentDefinition definition, AgentRequest request) {
            this.definition = definition;
            this.request = request;
        }

        @Override
        public AgentRequest request() {
            return request;
        }

        @Override
        public AgentResponse run(Consumer<AgentStep> steps, Consumer<String> tokens) {
            return runtimes.run(definition, request, steps, tokens);
        }
    }

    private AgentDefinition resolve(String tenantId, String appId, String versionId, boolean debug) {
        AppEntity app = drafts.require(tenantId, appId);
        return debug ? drafts.toDefinition(app) : versions.definition(tenantId, appId, versionId);
    }

    @Override
    public Map<String, Object> invocationConfig(String tenantId, String appId, boolean debug, String entry) {
        AgentDefinition definition = resolve(tenantId, appId, null, debug);
        return definition.getUserInputFormJson() == null
                ? Map.of("mode", "legacy")
                : AgentInvocationSupport.require(invocation).config(definition, entry);
    }

    @Override
    public PreparedAgent prepare(String tenantId, String appId, String versionId, boolean debug, AgentRequest request) {
        return bind(resolve(tenantId, appId, versionId, debug), request);
    }

    private PreparedAgent bind(AgentDefinition definition, AgentRequest request) {
        request = request.forOutputContract(definition);
        if (request.getChatOverrides() != null && "PLUGIN".equalsIgnoreCase(definition.getRuntimeType()))
            throw new io.aigoodle.common.exception.PlatformException(
                    "invalid_parameter", "插件 Agent 不支持多轮消息和模型生成参数", null);
        if (definition.getUserInputFormJson() != null) {
            var bound = AgentInvocationSupport.require(invocation).bind(definition, request);
            return new PreparedAgent(bound.definition(), bound.request());
        }
        var inputs = request.getVariables();
        if (inputs != null
                && (inputs.containsKey("configRevision")
                        || inputs.get("data") instanceof Map<?, ?> data && data.containsKey("configRevision")))
            throw new PlatformException("config_changed", "应用参数已更新，请刷新后重新提交", null);
        return new PreparedAgent(definition, request);
    }

    /** A delegation tool has no independent approval channel. Refuse before opening a child run. */
    @Override
    public AgentResponse runDelegated(String tenantId, String appId, AgentRequest request) {
        drafts.require(tenantId, appId);
        var agent = versions.definition(tenantId, appId, null);
        if (!agent.getApprovalRequiredTools().isEmpty()) {
            throw new io.aigoodle.common.exception.PlatformException(
                    "delegation_requires_workflow",
                    "This Agent needs approvals. Use a published Agent or AUTO workflow node.",
                    null);
        }
        return bind(agent.toBuilder().toolSelectionConfigured(true).build(), request)
                .run(null, null);
    }

    @Override
    public List<AgentMessage> history(String tenantId, String appId, String conversationId, int max) {
        return drafts.history(tenantId, appId, conversationId, max);
    }
}
