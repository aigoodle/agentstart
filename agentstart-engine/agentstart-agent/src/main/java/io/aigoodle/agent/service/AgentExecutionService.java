package io.aigoodle.agent.service;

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

/** One tenant-safe execution facade shared by Web, channel and completion adapters. */
public final class AgentExecutionService {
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

    /** Authorize and bind a single version before starting chat or persisting its first event. */
    public final class PreparedAgent {
        private final AgentDefinition definition;
        private final AgentRequest request;

        private PreparedAgent(AgentDefinition definition, AgentRequest request) {
            this.definition = definition;
            this.request = request;
        }

        public AgentRequest request() {
            return request;
        }

        public AgentResponse run(Consumer<AgentStep> steps, Consumer<String> tokens) {
            return runtimes.run(definition, request, steps, tokens);
        }
    }

    private AgentDefinition resolve(String tenantId, String appId, String versionId, boolean debug) {
        AppEntity app = drafts.require(tenantId, appId);
        return debug ? drafts.toDefinition(app) : versions.definition(tenantId, appId, versionId);
    }

    public Map<String, Object> invocationConfig(String tenantId, String appId, boolean debug, String entry) {
        AgentDefinition definition = resolve(tenantId, appId, null, debug);
        return definition.getUserInputFormJson() == null
                ? Map.of("mode", "legacy")
                : AgentInvocationSupport.require(invocation).config(definition, entry);
    }

    public PreparedAgent prepare(
            String tenantId, String appId, String versionId, boolean debug, AgentRequest request) {
        return bind(resolve(tenantId, appId, versionId, debug), request);
    }

    private PreparedAgent bind(AgentDefinition definition, AgentRequest request) {
        if (definition.getUserInputFormJson() != null) {
            var bound = AgentInvocationSupport.require(invocation).bind(definition, request);
            return new PreparedAgent(bound.definition(), bound.request());
        }
        var inputs = request.getVariables();
        if (inputs != null && (inputs.containsKey("configRevision")
                || inputs.get("data") instanceof Map<?, ?> data && data.containsKey("configRevision")))
            throw new PlatformException("config_changed", "应用参数已更新，请刷新后重新提交", null);
        return new PreparedAgent(definition, request);
    }

    /** Production path: always executes an immutable current or explicitly pinned version. */
    public AgentResponse runPublished(
            String tenantId,
            String appId,
            String versionId,
            AgentRequest request,
            Consumer<AgentStep> steps,
            Consumer<String> tokens) {
        return prepare(tenantId, appId, versionId, false, request).run(steps, tokens);
    }

    /** A delegation tool has no independent approval channel. Refuse before opening a child run. */
    public AgentResponse runDelegated(String tenantId, String appId, AgentRequest request) {
        drafts.require(tenantId, appId);
        var agent = versions.definition(tenantId, appId, null);
        if (!agent.getApprovalRequiredTools().isEmpty()) {
            throw new io.aigoodle.common.exception.PlatformException(
                    "delegation_requires_workflow",
                    "This Agent needs approvals. Use a published Agent or AUTO workflow node.",
                    null);
        }
        return bind(agent.toBuilder().toolSelectionConfigured(true).build(), request).run(null, null);
    }

    /** Administrator preview path: executes the mutable tenant-owned draft intentionally. */
    public AgentResponse previewDraft(
            String tenantId, String appId, AgentRequest request, Consumer<AgentStep> steps, Consumer<String> tokens) {
        return prepare(tenantId, appId, null, true, request).run(steps, tokens);
    }

    public List<AgentMessage> history(String tenantId, String appId, String conversationId, int max) {
        return drafts.history(tenantId, appId, conversationId, max);
    }
}
