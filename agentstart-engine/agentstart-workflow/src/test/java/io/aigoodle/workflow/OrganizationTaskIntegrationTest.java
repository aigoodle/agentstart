package io.aigoodle.workflow;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import io.aigoodle.workflow.node.builtin.*;
import io.aigoodle.workflow.service.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes = WorkflowTestApplication.class)
class OrganizationTaskIntegrationTest {
    private static final String TENANT = "org-workflow-test";
    private static final Map<String, Object> DONE =
            Map.of("outcome", "SUBMITTED", "assigneeUserId", "buyer", "result", Map.of("amount", 40));

    @Autowired
    WorkflowCheckpointStore store;

    @Autowired
    PlatformTransactionManager transactions;

    private final String runId = UUID.randomUUID().toString();
    private final List<OrganizationTaskBridge.Request> created = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<String> closed = new ArrayList<>();
    private final AtomicInteger downstream = new AtomicInteger();
    private final OrganizationTaskBridge bridge = new OrganizationTaskBridge() {
        @Override
        public CurrentUser executionUser(String tenant, String id) {
            assertEquals(TENANT, tenant);
            assertEquals("requester", id);
            return CurrentUser.builder()
                    .principalType(io.aigoodle.common.context.PrincipalType.USER)
                    .tenantId(tenant)
                    .userId(id)
                    .roles(Set.of("updated"))
                    .build();
        }

        @Override
        public void validate(String tenantId, Map<String, Object> data) {}

        @Override
        public void create(Request request) {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals("WAITING", store.require(TENANT, runId).getStatus());
            created.add(request);
        }

        @Override
        public void close(String tenant, String run, String node, String wait, String status) {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(created.getFirst().waitId(), wait);
            closed.add(status);
        }
    };

    private PersistentWorkflowRunner runner() {
        var end = new EndNodeExecutor() {
            @Override
            public NodeResult execute(NodeDef node, ExecutionContext context) {
                downstream.incrementAndGet();
                return super.execute(node, context).output("owner", UserContextHolder.currentUserId());
            }
        };
        var engine = new WorkflowEngine(
                new NodeExecutorRegistry(List.of(new StartNodeExecutor(), new OrganizationTaskNodeExecutor(), end)));
        var runner = new PersistentWorkflowRunner(engine, store);
        runner.setOrganizationTasks(() -> bridge);
        return runner;
    }

    private static NodeDef task(String id) {
        return NodeDef.of(id, NodeType.ORG_TASK)
                .with("title", "核对{{#start.sku#}}")
                .with("taskType", "quote")
                .with("inputs", Map.of("sku", "{{#start.sku#}}", "count", "{{#start.count#}}"))
                .with("delivery", Map.of("conversationId", "{{#start.group#}}"))
                .with("timeoutSeconds", 7200)
                .with("assignment", Map.of("mode", "USER", "userId", "{{#start.buyer#}}"))
                .with("execution", Map.of("mode", "HUMAN_ONLY"))
                .with(
                        "resultSchema",
                        Map.of(
                                "type",
                                "object",
                                "required",
                                List.of("amount"),
                                "properties",
                                Map.of("amount", Map.of("type", "integer", "minimum", 1))));
    }

    private static WorkflowGraph graph() {
        return new WorkflowGraph()
                .addNode(NodeDef.of("start", NodeType.START))
                .addNode(task("purchase"))
                .addNode(NodeDef.of("end", NodeType.END).with("outputs", Map.of("outcome", "{{#purchase.outcome#}}")))
                .addEdge(EdgeDef.of("start", "purchase"))
                .addEdge(EdgeDef.of("purchase", "end"));
    }

    private WorkflowRunResult start(String version, String resourceTenant) {
        return UserContextHolder.callAs(
                CurrentUser.builder()
                        .principalType(io.aigoodle.common.context.PrincipalType.USER)
                        .tenantId(TENANT)
                        .userId("requester")
                        .build(),
                () -> runner().start(
                                TENANT,
                                "pub",
                                version,
                                graph(),
                                Map.of(
                                        "sku", "A001", "count", 7, "buyer", "buyer", "group", "group-3", "secret",
                                        "hidden"),
                                "conversation",
                                WorkflowRunOptions.defaults()
                                        .withRunId(runId)
                                        .withAppId("app")
                                        .withResourceTenantId(resourceTenant)));
    }

    private void accept(String wait, Map<String, Object> outputs) {
        runner().acceptOrganizationTask(
                        TENANT, runId, "purchase", wait, created.getFirst().workItemId(), 1, "buyer", outputs);
    }

    @Test
    void submittedTaskContinuesOnlyOnceAfterCommitUnderOriginalIdentity() throws Exception {
        WorkflowRunResult waiting = start("v2", TENANT);
        assertEquals(WorkflowRunStatus.WAITING, waiting.getStatus(), waiting.getError());
        assertNull(waiting.getWaitRequest().resumeToken());
        var task = created.getFirst();
        assertEquals("requester", task.requesterUserId());
        assertEquals("核对A001", task.data().get("title"));
        assertEquals(Map.of("sku", "A001", "count", 7), task.data().get("inputs"));
        assertEquals(Map.of("conversationId", "group-3"), task.data().get("delivery"));
        assertEquals(Map.of("mode", "USER", "userId", "buyer"), task.data().get("assignment"));
        assertEquals(
                Map.of("workItemId", task.workItemId()),
                waiting.getWaitRequest().inputSchema());
        assertThrows(PlatformException.class, () -> runner().signalTrusted(
                        TENANT, runId, "e", DONE, "buyer", WorkflowRunOptions.defaults()));
        assertThrows(PlatformException.class, () -> runner().signalByCorrelation(
                        TENANT, task.waitId(), null, "e", DONE, WorkflowRunOptions.defaults()));
        assertThrows(PlatformException.class, () -> runner().resume(TENANT, runId, WorkflowRunOptions.defaults()));
        assertThrows(IllegalStateException.class, () -> accept(task.waitId(), DONE));
        var tx = new TransactionTemplate(transactions);
        assertThrows(PlatformException.class, () -> tx.executeWithoutResult(status -> accept("old", DONE)));
        assertThrows(
                PlatformException.class,
                () -> tx.executeWithoutResult(status -> accept(
                        task.waitId(),
                        Map.of("outcome", "SUBMITTED", "assigneeUserId", "buyer", "result", Map.of("amount", 0)))));
        tx.executeWithoutResult(status -> {
            accept(task.waitId(), DONE);
            status.setRollbackOnly();
        });
        assertEquals("WAITING", store.require(TENANT, runId).getStatus());
        assertEquals(0, downstream.get());
        tx.executeWithoutResult(status -> accept(task.waitId(), DONE));
        for (int i = 0;
                i < 250 && !"SUCCEEDED".equals(store.require(TENANT, runId).getStatus());
                i++) Thread.sleep(20);
        assertEquals("SUCCEEDED", store.require(TENANT, runId).getStatus());
        assertThrows(PlatformException.class, () -> runner().snapshot(TENANT, runId));
        var captured = UserContextHolder.callAs(
                CurrentUser.builder()
                        .principalType(io.aigoodle.common.context.PrincipalType.USER)
                        .tenantId(TENANT)
                        .userId("requester")
                        .build(),
                () -> runner().snapshot(TENANT, runId).result());
        assertEquals("requester", captured.output("owner"));
        assertEquals("SUBMITTED", captured.output("outcome"));
        assertThrows(PlatformException.class, () -> tx.executeWithoutResult(status -> accept(task.waitId(), DONE)));
        assertEquals(1, downstream.get());
        assertEquals(1, created.size());
    }

    @Test
    void onlyPublishedSameTenantGraphsCreateWork() {
        assertThrows(PlatformException.class, () -> start("v1", "another-tenant"));
        assertEquals("SIMULATED", start("draft", TENANT).output("outcome"));
        assertTrue(created.isEmpty());
        var unknown = graph();
        unknown.node("end").with("outputs", Map.of("answer", "{{#purchase._resume#}}"));
        var invalidOutput = assertThrows(PlatformException.class, () -> new WorkflowCompiler().compile(unknown));
        assertEquals("unknown_organization_output", invalidOutput.getCode());
        assertThrows(PlatformException.class, () -> OrganizationTaskContract.validate(task("sys")));
        assertThrows(
                PlatformException.class,
                () -> OrganizationTaskContract.validate(task("x").with("timeoutSeconds", 2.4)));
        var invalid = graph().addNode(task("parallel")).addEdge(EdgeDef.of("start", "parallel"));
        assertThrows(PlatformException.class, () -> new WorkflowCompiler().compile(invalid));
        var node = task("x");
        assertThrows(
                PlatformException.class,
                () -> OrganizationTaskContract.completion(
                        node, "id", Map.of("outcome", "REJECTED", "assigneeUserId", "a")));
        assertEquals(
                "declined",
                OrganizationTaskContract.completion(
                                node, "id", Map.of("outcome", "REJECTED", "assigneeUserId", "a", "reason", "declined"))
                        .get("reason"));
        assertThrows(
                PlatformException.class,
                () -> OrganizationTaskContract.validate(
                        node.with("resultSchema", Map.of("type", "object", "$ref", "https://example.invalid"))));
    }

    @Test
    void cancellationInvalidatesStaleTimeoutAndCompletion() {
        start("v1", TENANT);
        var old = store.require(TENANT, runId);
        assertTrue(runner().cancel(TENANT, runId, "cancel"));
        assertFalse(runner().timeoutWait(old));
        assertEquals(List.of("CANCELLED"), closed);
        assertThrows(PlatformException.class, () -> new TransactionTemplate(transactions)
                .executeWithoutResult(status -> accept(created.getFirst().waitId(), DONE)));
    }

    @Test
    void timeoutClosesWorkItemWithinTheTransitionTransaction() {
        start("v1", TENANT);
        var wait = store.require(TENANT, runId);
        wait.setWaitExpiresAt(LocalDateTime.now().minusSeconds(1));
        assertTrue(runner().timeoutWait(wait));
        assertEquals(List.of("EXPIRED"), closed);
        assertEquals("TIMED_OUT", store.require(TENANT, runId).getStatus());
    }
}
