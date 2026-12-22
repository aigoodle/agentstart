package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.workflow.engine.OrganizationTaskContract;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Explicitly launch a published workflow once, from a message visible to the caller. */
public class OrganizationFlowLaunch {
    private final OrganizationStore store;
    private final OrganizationDirectory directory;
    private final OrganizationMessages messages;
    private final AppService apps;
    private final WorkflowService workflows;

    OrganizationFlowLaunch(
            OrganizationStore store,
            OrganizationDirectory directory,
            OrganizationMessages messages,
            AppService apps,
            WorkflowService workflows) {
        this.store = store;
        this.directory = directory;
        this.messages = messages;
        this.apps = apps;
        this.workflows = workflows;
    }

    public List<Map<String, Object>> candidates() {
        var tenant = directory.caller().getTenantId();
        List<Map<String, Object>> items = new ArrayList<>();
        for (var app : apps.listPublishedWorkflowApps(tenant)) {
            try {
                if (eligible(tenant, app))
                    items.add(fields("appId", app.getId(), "name", app.getName(), "workflowId", app.getWorkflowId()));
            } catch (PlatformException unavailable) {
                // Ignore unpublished or no longer accessible snapshots.
            }
        }
        return items;
    }

    private boolean eligible(String tenant, AppEntity app) {
        if (app == null
                || !tenant.equals(app.getTenantId())
                || !"workflow".equalsIgnoreCase(app.getMode())
                || !Boolean.TRUE.equals(app.getPublished())
                || blank(app.getWorkflowId())
                || "disabled".equalsIgnoreCase(app.getStatus())) return false;
        var definition = workflows.require(tenant, app.getWorkflowId());
        if (!app.getId().equals(definition.getAppId())
                || !tenant.equals(definition.getTenantId())
                || !Boolean.TRUE.equals(definition.getPublished())
                || blank(definition.getVersion())
                || "draft".equalsIgnoreCase(definition.getVersion())) return false;
        var graph = workflows.graphOf(definition);
        if (!OrganizationTaskContract.contains(graph)) return false;
        // IM may only pass these three fields. Do not start a graph with missing mandatory inputs.
        var allowed = Set.of("description", "conversationId", "messageId");
        for (var variable : graph.startNode().getMapList("variables"))
            if (Boolean.TRUE.equals(variable.get("required"))
                    && !allowed.contains(String.valueOf(variable.get("name")))) return false;
        return true;
    }

    private record Reservation(String runId, String text, boolean fresh) {}

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Map<String, Object> launch(String appId, Map<String, Object> body) {
        var caller = directory.caller();
        String tenant = caller.getTenantId(), user = caller.getUserId();
        String conversation = required(body, "conversationId", 128);
        String message = required(body, "messageId", 128);
        String workflow = required(body, "workflowId", 128);
        String key = required(body, "clientRequestId", 128);
        var app = apps.require(tenant, appId);
        if (!appId.equals(app.getId()) || !workflow.equals(app.getWorkflowId()) || !eligible(tenant, app))
            throw bad("流程已变更或不适用于该消息，请重新选择");
        var reservation = Objects.requireNonNull(store.tx.execute(tx -> {
            messages.source(tenant, user, conversation, message);
            var source = store.one(
                    """
                    SELECT m.body FROM im_message m JOIN im_member p
                    ON m.tenant_id=p.tenant_id AND m.conversation_id=p.conversation_id
                    WHERE m.tenant_id=? AND m.conversation_id=? AND m.id=? AND p.user_id=?
                    AND m.seq>=p.visible_from AND m.sender_type='USER' AND m.work_item_id IS NULL
                    """,
                    tenant,
                    conversation,
                    message,
                    user);
            String description = required(source, "body", 32000);
            String proposed = uid();
            var request = store.reserve(tenant, user, "launch:" + appId, key, body, proposed);
            boolean fresh = !request.duplicate()
                    && store.db.update(
                                    """
                    INSERT INTO org_flow_launch(tenant_id,conversation_id,message_id,app_id,workflow_id,
                    requester_user_id,run_id,created_at) VALUES(?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                    """,
                                    tenant,
                                    conversation,
                                    message,
                                    appId,
                                    workflow,
                                    user,
                                    proposed,
                                    now())
                            == 1;
            var saved = store.one(
                    """
                    SELECT run_id,requester_user_id,workflow_id FROM org_flow_launch
                    WHERE tenant_id=? AND conversation_id=? AND message_id=? AND app_id=?
                    """,
                    tenant,
                    conversation,
                    message,
                    appId);
            if (!user.equals(saved.get("requester_user_id")) || !workflow.equals(saved.get("workflow_id")))
                throw conflict();
            String id = (String) saved.get("run_id");
            if (!fresh && !request.duplicate())
                store.db.update(
                        """
                    UPDATE org_request SET resource_id=? WHERE tenant_id=? AND user_id=? AND request_key=?
                    """,
                        id,
                        tenant,
                        user,
                        key);
            return new Reservation(id, description, fresh);
        }));

        // The claim is committed before any node executes. Retries can only read the durable run.
        try {
            if (reservation.fresh()) {
                var result = workflows.launchOrganizationFlow(
                        appId, workflow, reservation.runId(), reservation.text(), conversation, message);
                return view(result);
            }
            return view(workflows.snapshot(tenant, reservation.runId()).result());
        } catch (RuntimeException uncertain) {
            LoggerFactory.getLogger(getClass())
                    .warn(
                            "Organization launch {} requires reconciliation ({})",
                            reservation.runId(),
                            uncertain.getClass().getSimpleName());
            return fields("status", "UNCERTAIN", "runId", reservation.runId());
        }
    }

    private static Map<String, Object> view(WorkflowRunResult result) {
        var wait = result.getWaitRequest();
        Object item = wait != null && wait.type() == NodeType.ORG_TASK
                ? wait.inputSchema().get("workItemId")
                : null;
        return fields("status", result.getStatus().name(), "runId", result.getRunId(), "workItemId", item);
    }
}
