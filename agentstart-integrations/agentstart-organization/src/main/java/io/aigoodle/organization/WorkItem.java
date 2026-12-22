package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;

import java.util.*;
import lombok.Data;

/** Internal database row. The API exposes only the per-viewer projection. */
@Data
final class WorkItem {
    String tenantId, id, requesterUserId, assigneeUserId, supervisorId, status, title, description, taskType;
    String assignmentJson,
            executionMode,
            resultSchema,
            resultJson,
            agentRunId,
            conversationId,
            messageId,
            parentId,
            runId,
            nodeId,
            waitId;
    long version, assignmentRevision, createdAt, updatedAt;
    Long dueAt, remindAt, escalateAt, acceptedAt;

    boolean closed() {
        return Set.of("COMPLETED", "REJECTED", "CANCELLED", "EXPIRED").contains(status);
    }

    boolean expired() {
        return dueAt != null && dueAt <= now();
    }

    boolean visible(String user) {
        return user.equals(requesterUserId) || user.equals(assigneeUserId) || user.equals(supervisorId);
    }

    boolean mayDraft(String user) {
        return user.equals(assigneeUserId) && !closed() && !expired() && !agentWorking();
    }

    boolean agentWorking() {
        return status.equals("IN_PROGRESS") && !"HUMAN_ONLY".equals(executionMode);
    }

    List<String> actions(String user) {
        var list = new ArrayList<String>();
        if (closed()) {
            if (user.equals(requesterUserId)
                    && !user.equals(assigneeUserId)
                    && status.equals("COMPLETED")
                    && acceptedAt == null) list.add("ACCEPT");
            return list;
        }
        if (expired()) return list;
        if (user.equals(requesterUserId) || user.equals(supervisorId)) {
            list.add("REASSIGN");
            if (runId == null && user.equals(requesterUserId)) list.add("CANCEL");
        }
        if (user.equals(assigneeUserId)) {
            if (agentWorking()) list.add("TAKEOVER");
            else if (status.equals("WAITING_REVIEW")) {
                list.add("CONFIRM");
                list.add("RETURN");
                list.add("TAKEOVER");
            } else {
                if (status.equals("ASSIGNED")) list.add("CLAIM");
                if (status.equals("NEEDS_ATTENTION") && !"HUMAN_ONLY".equals(executionMode)) list.add("RETRY");
                list.add("SUBMIT");
            }
            list.add("REJECT");
        }
        return list;
    }

    void check(Map<String, Object> body) {
        if (number(body, "expectedVersion") != version || number(body, "assignmentRevision") != assignmentRevision)
            throw conflict();
    }
}
