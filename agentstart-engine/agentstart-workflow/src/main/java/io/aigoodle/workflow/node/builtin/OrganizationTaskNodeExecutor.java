package io.aigoodle.workflow.node.builtin;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.node.WorkflowWaitRequest;
import java.util.Map;
import java.util.UUID;

/** The runner creates the task only when this wait has won the durable checkpoint CAS. */
public final class OrganizationTaskNodeExecutor extends AbstractWaitNodeExecutor {
    @Override
    public NodeType type() {
        return NodeType.ORG_TASK;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        if (!context.isOrganizationDispatchEnabled()) {
            return NodeResult.of("outcome", "SIMULATED")
                    .output("workItemId", "preview-" + node.getId())
                    .output("result", Map.of());
        }
        Object completion = context.getPool().namespace(node.getId()).get("_resume");
        if (completion != null) return resumed(node, completion);
        return NodeResult.waiting(new WorkflowWaitRequest(
                type(),
                UUID.randomUUID().toString(),
                Map.of("workItemId", IdWorker.getIdStr()),
                expiresAt(node),
                null,
                null));
    }
}
