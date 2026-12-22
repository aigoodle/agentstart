package io.aigoodle.workflow.service;

import io.aigoodle.common.context.CurrentUser;
import java.time.Instant;
import java.util.Map;

/**
 * Tenant-local adapter supplied by the organization module. create and close join the
 * checkpoint transaction. They must enqueue notifications, never call external services.
 */
public interface OrganizationTaskBridge {
    record Request(
            String tenantId,
            String requesterUserId,
            String runId,
            String nodeId,
            String waitId,
            String workItemId,
            String workflowId,
            String appId,
            String conversationId,
            Instant expiresAt,
            Map<String, Object> data) {}

    void create(Request request);

    void close(String tenantId, String runId, String nodeId, String waitId, String status);

    /** Rehydrate current authority on every continuation, never borrow the approver's principal. */
    CurrentUser executionUser(String tenantId, String userId);

    /** Resolve static references when publishing. Dynamic arguments are checked at dispatch. */
    void validate(String tenantId, Map<String, Object> data);
}
