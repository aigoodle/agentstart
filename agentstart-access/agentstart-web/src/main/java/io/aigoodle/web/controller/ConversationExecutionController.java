package io.aigoodle.web.controller;

import io.aigoodle.agent.service.AppService;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.workflow.service.WorkflowService;
import io.aigoodle.workflow.entity.WorkflowRunEntity;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnBean({WorkflowService.class, AppConversationService.class})
@RequestMapping("/apps/{appId}/conversations/{conversationId}/executions")
public class ConversationExecutionController {
    private final AppService apps;
    private final AppConversationService conversations;
    private final WorkflowService workflows;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.aigoodle.observability.service.LlmMetricsService metrics;

    @GetMapping("/model-calls")
    public ApiResponse<List<io.aigoodle.observability.entity.LlmCallRecord>> calls(
            @PathVariable String appId, @PathVariable String conversationId) {
        String tenant = UserContextHolder.currentTenantId();
        apps.require(tenant, appId);
        conversations.require(tenant, appId, conversationId);
        return ApiResponse.ok(metrics == null ? List.of() : metrics.conversationCalls(tenant, appId, conversationId));
    }

    public ConversationExecutionController(AppService apps, AppConversationService conversations, WorkflowService workflows) {
        this.apps = apps;
        this.conversations = conversations;
        this.workflows = workflows;
    }

    @GetMapping
    public ApiResponse<List<WorkflowRunEntity>> list(@PathVariable String appId, @PathVariable String conversationId) {
        String tenant = UserContextHolder.currentTenantId();
        apps.require(tenant, appId);
        conversations.require(tenant, appId, conversationId);
        return ApiResponse.ok(workflows.conversationRuns(tenant, appId, conversationId));
    }
}
