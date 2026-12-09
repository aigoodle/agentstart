package io.aigoodle.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.aigoodle.agent.service.AppConversationService;
import io.aigoodle.agent.service.AppPermissionService;
import io.aigoodle.memory.*;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.mapper.WorkflowMapper;
import io.aigoodle.workflow.mapper.WorkflowRunMapper;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

@SpringBootTest(classes = WorkflowTestApplication.class)
class WorkflowPreviewLoggingIntegrationTest {
    @Autowired
    ApplicationContext context;

    @Autowired
    WorkflowMapper definitions;

    @Autowired
    WorkflowRunMapper runs;

    @Autowired
    WorkflowEngine engine;

    @Autowired
    AppConversationService conversations;

    @Autowired
    MemoryManager memory;

    @Test
    void previewPersistsAnAppConversationOrderedAnswersAndNodeInputsAndOutputs() {
        String conversationId = "audit-conversation-" + "x".repeat(160);
        var service = new WorkflowService(
                definitions, runs, engine, null, context.getBeanProvider(AppConversationService.class));
        service.setAppPermissions(mock(AppPermissionService.class));
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of("first", NodeType.ANSWER).with("answer", "first answer\n"));
        graph.addNode(NodeDef.of("second", NodeType.ANSWER).with("answer", "second answer"));
        graph.addEdge(EdgeDef.of("start", "first"));
        graph.addEdge(EdgeDef.of("first", "second"));
        var result = service.runGraphForTenant(
                new ObjectMapper().valueToTree(graph),
                Map.of("query", "question", "password", "hidden"),
                conversationId,
                "default",
                "audit-app",
                null);
        assertThat(result.isSuccess()).isTrue();
        assertThat(conversations.listByApp("default", "audit-app")).hasSize(1);
        assertThat(conversations.listByApp("default", "other-audit-app")).isEmpty();
        var messages = memory.recall(new MemoryQuery(
                "default", null, conversationId, null, Set.of(MemoryTier.CONVERSATION), 100, null, "audit-app"));
        assertThat(messages).extracting(MemoryItem::content).containsExactly("question", "first answer\nsecond answer");
        assertThat(memory.recall(new MemoryQuery(
                        "default",
                        null,
                        conversationId,
                        null,
                        Set.of(MemoryTier.CONVERSATION),
                        100,
                        null,
                        "other-audit-app")))
                .isEmpty();
        var recorded = service.conversationRuns("default", "audit-app", conversationId);
        assertThat(recorded).singleElement().satisfies(run -> {
            assertThat(run.getStepsJson())
                    .contains("inputs", "outputs", "question", "first answer", "second answer", "[REDACTED]");
            assertThat(run.getStepsJson()).doesNotContain("\"configuration\"", "\"variables\":{\"sys\"");
            assertThat(run.getStepsJson()).doesNotContain("hidden");
            assertThat(run.getElapsedMillis()).isNotNull();
        });
        assertThat(service.conversationRuns("default", "other-audit-app", conversationId))
                .isEmpty();
    }
}
