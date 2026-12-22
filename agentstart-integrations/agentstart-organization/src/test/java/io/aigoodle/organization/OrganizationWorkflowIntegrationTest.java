package io.aigoodle.organization;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.engine.*;
import io.aigoodle.workflow.entity.WorkflowEntity;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.mapper.*;
import io.aigoodle.workflow.node.builtin.*;
import io.aigoodle.workflow.service.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

/** The durable engine and organization service must use the very same transaction manager. */
@SpringJUnitConfig(OrganizationWorkflowIntegrationTest.Database.class)
class OrganizationWorkflowIntegrationTest {
    @Configuration
    @EnableTransactionManagement
    static class Database {
        @Bean
        DataSource dataSource() {
            var source = new DriverManagerDataSource(
                    "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
            new ResourceDatabasePopulator(
                            new ClassPathResource("db/workflow-schema.sql"),
                            new ClassPathResource("db/organization-schema.sql"),
                            new ClassPathResource("db/organization-launch-schema.sql"),
                            new ClassPathResource("db/organization-agent-schema.sql"))
                    .execute(source);
            return source;
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }

        @Bean
        SqlSessionTemplate sessions(DataSource source) throws Exception {
            var bean = new MybatisSqlSessionFactoryBean();
            bean.setDataSource(source);
            var sessions = Objects.requireNonNull(bean.getObject());
            for (Class<?> type : List.of(
                    WorkflowCheckpointMapper.class,
                    WorkflowRunNodeMapper.class,
                    WorkflowExecutionEventMapper.class,
                    WorkflowResumeSignalMapper.class,
                    WorkflowMapper.class,
                    WorkflowRunMapper.class)) {
                sessions.getConfiguration().addMapper(type);
            }
            return new SqlSessionTemplate(sessions);
        }

        @Bean
        WorkflowCheckpointStore checkpoints(SqlSessionTemplate sql) {
            return new WorkflowCheckpointStore(
                    sql.getMapper(WorkflowCheckpointMapper.class),
                    sql.getMapper(WorkflowRunNodeMapper.class),
                    sql.getMapper(WorkflowExecutionEventMapper.class),
                    sql.getMapper(WorkflowResumeSignalMapper.class));
        }
    }

    @Autowired
    WorkflowCheckpointStore checkpoints;

    @Autowired
    DataSourceTransactionManager tx;

    @Autowired
    DataSource source;

    @Autowired
    SqlSessionTemplate sql;

    private OrganizationMessages messages;
    private WorkflowEngine engine;
    private final String tenant = UUID.randomUUID().toString();
    private OrganizationStore store;
    private OrganizationDirectory directory;
    private OrganizationWork work;
    private OrganizationWorker worker;
    private PersistentWorkflowRunner runner;

    @BeforeEach
    void setup() {
        var settings = new OrganizationProperties(
                List.of(member("requester"), member("buyer"), member("replacement")), List.of());
        directory = new OrganizationDirectory(
                new ConfiguredDirectory.Users(settings, null), new ConfiguredDirectory.Departments(settings));
        store = new OrganizationStore(new JdbcTemplate(source), new TransactionTemplate(tx));
        var agents = mock(OrganizationAgentService.class);
        when(agents.resolve(eq(tenant), eq("requester"), anyMap())).thenReturn("buyer");
        when(agents.mode(eq(tenant), anyString(), eq("HUMAN_ONLY"), eq("quote")))
                .thenReturn("HUMAN_ONLY");
        messages = new OrganizationMessages(store, directory, agents);
        engine = new WorkflowEngine(new NodeExecutorRegistry(
                List.of(new StartNodeExecutor(), new OrganizationTaskNodeExecutor(), new EndNodeExecutor())));
        runner = new PersistentWorkflowRunner(engine, checkpoints);
        work = new OrganizationWork(store, directory, messages, agents, () -> runner);
        runner.setOrganizationTasks(() -> work);
        worker = new OrganizationWorker(store, directory, messages, work, agents);
    }

    private OrganizationProperties.Member member(String id) {
        return new OrganizationProperties.Member(tenant, id, id, "main", Set.of("staff"), "ACTIVE", null);
    }

    private WorkflowGraph graph() {
        var task = NodeDef.of("quote", NodeType.ORG_TASK)
                .with("title", "核对报价")
                .with("taskType", "quote")
                .with("inputs", Map.of("description", "{{#start.description#}}"))
                .with("assignment", Map.of("mode", "USER", "userId", "buyer"))
                .with("execution", Map.of("mode", "HUMAN_ONLY"))
                .with("timeoutSeconds", 7200)
                .with(
                        "resultSchema",
                        Map.of(
                                "type",
                                "object",
                                "required",
                                List.of("supplier"),
                                "properties",
                                Map.of("supplier", Map.of("type", "string", "minLength", 1))));
        return new WorkflowGraph()
                .addNode(NodeDef.of("start", NodeType.START))
                .addNode(task)
                .addNode(NodeDef.of("end", NodeType.END)
                        .with("outputs", Map.of("answer", "{{#quote.result.supplier#}}")))
                .addEdge(EdgeDef.of("start", "quote"))
                .addEdge(EdgeDef.of("quote", "end"));
    }

    private WorkItem start() {
        var graph = graph();
        var result = UserContextHolder.callAs(
                directory.executionUser(tenant, "requester"),
                () -> runner.start(
                        tenant,
                        "published",
                        "v1",
                        graph,
                        Map.of("description", "询价"),
                        "session",
                        WorkflowRunOptions.defaults().withAppId("application")));
        assertEquals(WorkflowRunStatus.WAITING, result.getStatus());
        assertNull(result.getWaitRequest().resumeToken());
        String id = (String) result.getWaitRequest().inputSchema().get("workItemId");
        var observed = work.load(tenant, id, false);
        assertEquals(result.getRunId(), observed.runId);
        assertEquals("询价", observed.description);
        assertEquals("UNASSIGNED", observed.status);
        assertTrue(worker.runOne());
        var assigned = work.load(tenant, id, false);
        assertEquals("ASSIGNED", assigned.status);
        assertEquals("buyer", assigned.assigneeUserId);
        assertEquals(1, work.list(tenant, "buyer", "inbox").size());
        return assigned;
    }

    private static Map<String, Object> action(WorkItem item, String action) {
        return new LinkedHashMap<>(Map.of(
                "clientRequestId",
                UUID.randomUUID().toString(),
                "action",
                action,
                "expectedVersion",
                item.version,
                "assignmentRevision",
                item.assignmentRevision));
    }

    @Test
    void handoffRejectsOldOwnerAndCommitsExactlyOneSignalForTheNewOwner() throws Exception {
        var first = start();
        var transfer = action(first, "REASSIGN");
        transfer.put("assigneeUserId", "replacement");
        work.act(tenant, "requester", first.id, transfer);
        var assigned = work.load(tenant, first.id, false);
        assertTrue(assigned.assignmentRevision > first.assignmentRevision);
        var stale = action(first, "SUBMIT");
        stale.put("result", Map.of("supplier", "old"));
        assertThrows(PlatformException.class, () -> work.act(tenant, "buyer", first.id, stale));
        assertThrows(PlatformException.class, () -> work.act(tenant, "replacement", first.id, stale));
        var submit = action(assigned, "SUBMIT");
        submit.put("result", Map.of("supplier", ""));
        assertThrows(PlatformException.class, () -> work.act(tenant, "replacement", first.id, submit));
        assertEquals("WAITING", checkpoints.require(tenant, first.runId).getStatus());
        submit.put("result", Map.of("supplier", "vendor"));
        for (int i = 0; i < 2; i++) {
            assertEquals(
                    "COMPLETED",
                    work.act(tenant, "replacement", first.id, submit).get("status"));
        }
        for (int i = 0;
                i < 250
                        && !"SUCCEEDED"
                                .equals(checkpoints.require(tenant, first.runId).getStatus());
                i++) Thread.sleep(20);
        var snapshot = UserContextHolder.callAs(
                directory.executionUser(tenant, "requester"),
                () -> runner.snapshot(tenant, first.runId).result());
        assertTrue(snapshot.isSuccess(), snapshot.getError());
        assertEquals("vendor", snapshot.output("answer"));
        assertEquals(
                1,
                store.db.queryForObject(
                        "SELECT COUNT(*) FROM goodle_workflow_resume_signals WHERE tenant_id=? AND run_id=?",
                        Integer.class,
                        tenant,
                        first.runId));
    }

    @Test
    void cancelledWorkflowClosesTaskAndCannotBeResumedByAnOldCard() {
        var assigned = start();
        var service = new WorkflowService(
                sql.getMapper(WorkflowMapper.class), sql.getMapper(WorkflowRunMapper.class), engine, runner);
        UserContextHolder.runAs(directory.executionUser(tenant, "replacement"), () -> {
            assertThrows(PlatformException.class, () -> service.cancel(tenant, assigned.runId, "关闭流程"));
            assertThrows(PlatformException.class, () -> service.pause(tenant, assigned.runId, "暂停流程"));
        });
        UserContextHolder.runAs(
                directory.executionUser(tenant, "requester"),
                () -> assertTrue(service.cancel(tenant, assigned.runId, "关闭流程")));
        assertEquals("CANCELLED", work.detail(tenant, "buyer", assigned.id).get("status"));
        assertThrows(PlatformException.class, () -> work.act(tenant, "buyer", assigned.id, action(assigned, "CLAIM")));
        assertEquals("CANCELLED", checkpoints.require(tenant, assigned.runId).getStatus());
    }

    @Test
    void publicationValidatesTheDirectoryAndProtectsItsSnapshot() {
        var service = new WorkflowService(
                sql.getMapper(WorkflowMapper.class), sql.getMapper(WorkflowRunMapper.class), engine, runner);
        UserContextHolder.runAs(directory.executionUser(tenant, "requester"), () -> {
            var app = UUID.randomUUID().toString();
            var draft = graph();
            draft.node("quote").with("assignment", Map.of("mode", "USER", "userId", "outside-tenant"));
            service.save(app, tenant, "发布检查", "workflow", JsonUtils.mapper().valueToTree(draft));
            assertThrows(PlatformException.class, () -> service.publishDraft(app, "v1", ""));
            service.save(app, tenant, "发布检查", "workflow", JsonUtils.mapper().valueToTree(graph()));
            var published = service.publishDraft(app, "v1", "");
            assertTrue(published.getPublished());
            assertThrows(
                    PlatformException.class,
                    () -> service.update(
                            tenant,
                            published.getId(),
                            "覆盖已发布版本",
                            "workflow",
                            JsonUtils.mapper().valueToTree(draft)));
            assertTrue(work.list(tenant, "buyer", "inbox").isEmpty());
        });
    }

    @Test
    void oneVisibleMessageCreatesOnlyOnePublishedRunAndCard() {
        var app = new AppEntity();
        app.setId("quote-app");
        app.setTenantId(tenant);
        app.setMode("workflow");
        app.setName("申请报价");
        app.setWorkflowId(UUID.randomUUID().toString());
        app.setPublished(true);
        var apps = mock(AppService.class);
        when(apps.require(tenant, app.getId())).thenReturn(app);
        when(apps.listPublishedWorkflowApps(tenant)).thenReturn(List.of(app));
        var mapper = sql.getMapper(WorkflowMapper.class);
        var workflow = new WorkflowEntity();
        workflow.setId(app.getWorkflowId());
        workflow.setAppId(app.getId());
        workflow.setTenantId(tenant);
        workflow.setPublished(true);
        workflow.setVersion("v1");
        var graph = graph();
        graph.node("quote").with("delivery", Map.of("conversationId", "{{#start.conversationId#}}"));
        workflow.setGraph(JsonUtils.mapper().valueToTree(graph));
        mapper.insert(workflow);
        var service = new WorkflowService(mapper, sql.getMapper(WorkflowRunMapper.class), engine, runner);
        runner.setApplications(() -> apps);
        var launcher = new OrganizationFlowLaunch(store, directory, messages, apps, service);
        var group = messages.create(
                tenant,
                "requester",
                Map.of("type", "GROUP", "name", "采购群", "memberIds", List.of("buyer"), "clientRequestId", "create"));
        var id = (String) group.get("id");
        var message = messages.send(tenant, "buyer", id, Map.of("text", "紧急比价", "clientMessageId", "m1"));
        var input = new LinkedHashMap<String, Object>(Map.of(
                "workflowId",
                app.getWorkflowId(),
                "messageId",
                message.get("id"),
                "conversationId",
                id,
                "clientRequestId",
                "req1",
                "description",
                "client-forged-text"));
        UserContextHolder.runAs(
                directory.executionUser(tenant, "replacement"),
                () -> assertThrows(PlatformException.class, () -> launcher.launch(app.getId(), input)));
        UserContextHolder.runAs(directory.executionUser(tenant, "requester"), () -> {
            assertEquals(1, launcher.candidates().size());
            app.setStatus("disabled");
            assertTrue(launcher.candidates().isEmpty());
            assertThrows(PlatformException.class, () -> launcher.launch(app.getId(), input));
            app.setStatus("normal");
            var original = launcher.launch(app.getId(), input);
            assertEquals("WAITING", original.get("status"));
            assertEquals(original, launcher.launch(app.getId(), input));
            input.put("clientRequestId", "req2");
            assertEquals(original, launcher.launch(app.getId(), input));
            var item = work.load(tenant, (String) original.get("workItemId"), false);
            assertEquals("紧急比价", item.description);
            assertEquals(id, item.conversationId);
            assertEquals(original.get("runId"), item.runId);
            assertEquals(
                    1,
                    store.db.queryForObject(
                            "SELECT count(*) FROM im_message WHERE tenant_id=? AND work_item_id=?",
                            Integer.class,
                            tenant,
                            item.id));
            assertEquals(
                    1,
                    store.db.queryForObject(
                            "SELECT count(*) FROM goodle_workflow_checkpoints WHERE tenant_id=?",
                            Integer.class,
                            tenant));
            assertTrue(worker.runOne());

            // A crash before the workflow checkpoint is visible cannot cause a second execution.
            var crashed = spy(service);
            doThrow(new IllegalStateException("lost connection"))
                    .when(crashed)
                    .launchOrganizationFlow(
                            anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
            var failing = new OrganizationFlowLaunch(store, directory, messages, apps, crashed);
            var nextMessage = messages.send(tenant, "buyer", id, Map.of("text", "再次比价", "clientMessageId", "m2"));
            input.put("messageId", nextMessage.get("id"));
            input.put("clientRequestId", "req3");
            var uncertain = failing.launch(app.getId(), input);
            assertEquals("UNCERTAIN", uncertain.get("status"));
            input.put("clientRequestId", "req4");
            assertEquals(uncertain, failing.launch(app.getId(), input));
            verify(crashed, times(1))
                    .launchOrganizationFlow(
                            anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        });
    }
}
