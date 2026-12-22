package io.aigoodle.organization;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.runtime.AgentRunEvent;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real SQL mailbox, user directory, draft projection and action transactions. Only the AI platform is stubbed. */
class OrganizationExecutionIntegrationTest extends OrganizationAgentFixture {
    private OrganizationWork work;
    private OrganizationWorker worker;
    private OrganizationMessages messages;

    @BeforeEach
    void queue() {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var store = new OrganizationStore(jdbc, tx);
        messages = new OrganizationMessages(store, organization, service);
        work = new OrganizationWork(store, organization, messages, service, () -> {
            throw new AssertionError("Standalone work must not invoke a workflow");
        });
        worker = new OrganizationWorker(store, organization, messages, work, service);
        grant("b");
        as("a");
    }

    private String assign(String taskType, String description, String mode) {
        var data = Map.<String, Object>of(
                "clientRequestId",
                UUID.randomUUID().toString(),
                "taskType",
                taskType,
                "title",
                "交付",
                "description",
                description,
                "assignment",
                Map.of("mode", "USER", "userId", "b"),
                "execution",
                Map.of("mode", mode));
        var created = work.create("t", "a", data);
        assertThat(work.create("t", "a", data).get("id")).isEqualTo(created.get("id"));
        return (String) created.get("id");
    }

    private void model(Function<AgentRequest, String> output) {
        AtomicInteger ordinal = new AtomicInteger();
        when(runtime.run(any(), any())).thenAnswer(invocation -> {
            AgentRequest request = invocation.getArgument(1);
            assertThat(UserContextHolder.currentUserId()).isEqualTo("b");
            String id = "run-" + ordinal.incrementAndGet();
            request.getOnRunStarted().accept(id);
            var response = answer(output.apply(request));
            response.setRunId(id);
            return response;
        });
    }

    private Map<String, Object> act(String user, String id, String action, String reason) {
        var item = work.detail("t", user, id);
        return work.act(
                "t",
                user,
                id,
                Map.of(
                        "expectedVersion",
                        item.get("version"),
                        "assignmentRevision",
                        item.get("assignmentRevision"),
                        "clientRequestId",
                        UUID.randomUUID().toString(),
                        "action",
                        action,
                        "reason",
                        reason));
    }

    @Test
    void offlineDraftReturnAndConfirmationCreateEvidenceOnlyAfterAcceptance() {
        model(request -> request.getQuery().contains("核实交期") ? "已经补充交期说明" : "比较两家报价");
        String id = assign("procurement.compare_quotes", "报价需求", "DRAFT_CONFIRM");
        UserContextHolder.clear();
        assertThat(worker.runOne()).isTrue();
        assertThat(UserContextHolder.get()).isNull();
        as("b");
        assertThat(work.detail("t", "b", id))
                .containsEntry("status", "WAITING_REVIEW")
                .containsEntry("draft", "比较两家报价");
        assertThat(work.detail("t", "a", id)).doesNotContainKey("draft");
        assertThatThrownBy(() -> act("a", id, "CONFIRM", "")).isInstanceOf(PlatformException.class);
        assertThat(act("b", id, "RETURN", "核实交期")).containsEntry("status", "IN_PROGRESS");
        assertThat(worker.runOne()).isTrue();
        assertThat(work.detail("t", "b", id)).containsEntry("draft", "已经补充交期说明");
        assertThat(act("b", id, "CONFIRM", ""))
                .containsEntry("status", "COMPLETED")
                .containsEntry("result", Map.of("text", "已经补充交期说明"));
        assertThat(service.me("t", "b")).containsEntry("evidence", List.of());
        as("a");
        act("a", id, "ACCEPT", "");
        assertThat(jdbc.queryForList("select contribution from org_skill_evidence where tenant_id='t'", String.class))
                .containsExactly("HUMAN_REVIEW");
        assertThat(jdbc.queryForList(
                        """
                select agent_run_id from org_work_attempt where status='SUCCEEDED' and app_id='app'
                and agent_version_id='v1' and policy_version=1
                """,
                        String.class))
                .containsExactlyInAnyOrder("run-1", "run-2");
        assertThat(worker.runOne()).isFalse();
    }

    @Test
    void takeoverFencesAnAlreadyRunningAgent() {
        String id = assign("quote", "公司采购", "DRAFT_CONFIRM");
        model(request -> {
            assertThat(act("b", id, "TAKEOVER", "")).containsEntry("executionMode", "HUMAN_ONLY");
            return "过期回复";
        });
        assertThat(worker.runOne()).isTrue();
        assertThat(work.detail("t", "b", id)).containsEntry("draft", "").containsEntry("status", "IN_PROGRESS");
        assertThat(jdbc.queryForObject("select status from org_work_attempt", String.class))
                .isEqualTo("SUPERSEDED");
        assertThat(worker.runOne()).isFalse();
    }

    @Test
    void revokedGrantCannotWriteOrScheduleFutureWork() {
        String id = assign("quote", "交付", "DRAFT_CONFIRM");
        model(request -> {
            service.update("t", "b", Map.of("paused", true, "expectedVersion", 1));
            return "授权已过期";
        });
        assertThat(worker.runOne()).isTrue();
        assertThat(work.detail("t", "b", id))
                .containsEntry("status", "NEEDS_ATTENTION")
                .containsEntry("draft", "");
        assertThat(jdbc.queryForObject("select status from org_work_attempt", String.class))
                .isEqualTo("FAILED");
        String next = assign("quote", "交付", "DRAFT_CONFIRM");
        assertThat(work.detail("t", "b", next)).containsEntry("status", "ASSIGNED");
        assertThat(worker.runOne()).isFalse();
        verify(runtime, times(1)).run(any(), any());
    }

    @Test
    void autoCompletionRequiresIndependentlyVerifiedAnswerAndKeepsAgentAttribution() {
        model(request -> "42");
        String id = assign("math.calculate", "7*6", "AUTO_LIMITED");
        assertThat(worker.runOne()).isTrue();
        assertThat(work.detail("t", "a", id))
                .containsEntry("status", "COMPLETED")
                .containsEntry("result", Map.of("text", "42"));
        when(runtime.runEventsForTenant("t", "run-1", 0, 100))
                .thenReturn(List.of(new AgentRunEvent(
                        "tool",
                        "run-1",
                        1,
                        "TOOL_SUCCEEDED",
                        "{\"toolName\":\"calculator\",\"executionId\":\"run-1\"}",
                        null)));
        act("a", id, "ACCEPT", "");
        assertThat(jdbc.queryForList("select skill from org_skill_evidence where contribution='AGENT'", String.class))
                .containsExactlyInAnyOrder("math.calculate", "计算器");
        String mismatch = assign("math.calculate", "8*8", "AUTO_LIMITED");
        assertThat(worker.runOne()).isTrue();
        assertThat(work.detail("t", "b", mismatch))
                .containsEntry("status", "WAITING_REVIEW")
                .containsEntry("draft", "42")
                .doesNotContainKey("result");
    }

    @Test
    void publicAgentAnswersOnlyExplicitRequestsAndDoesNotCreateMessageLoops() {
        model(request -> "公开答复");
        String id = (String) messages.create(
                        "t",
                        "a",
                        Map.of(
                                "clientRequestId",
                                "create",
                                "type",
                                "GROUP",
                                "memberIds",
                                List.of("b", "c"),
                                "name",
                                "本周协作"))
                .get("id");
        messages.send("t", "a", id, Map.of("clientMessageId", "ordinary", "text", "请同事看一下"));
        assertThat(worker.runOne()).isFalse();
        assertThatThrownBy(() -> messages.send(
                        "t", "a", id, Map.of("clientMessageId", "private", "text", "无授权", "agentUserId", "c")))
                .isInstanceOf(PlatformException.class);
        var payload = Map.<String, Object>of("clientMessageId", "ask", "text", "请帮忙分析", "agentUserId", "b");
        var question = messages.send("t", "a", id, payload);
        messages.send("t", "a", id, payload);
        UserContextHolder.clear();
        assertThat(worker.runOne()).isTrue();
        assertThat(worker.runOne()).isFalse();
        as("a");
        var history = messages.history("t", "a", id, null, null, 20);
        assertThat(history).hasSize(3);
        assertThat(history.getLast())
                .containsEntry("senderType", "AGENT")
                .containsEntry("senderId", "b")
                .containsEntry("text", "公开答复")
                .containsEntry("replyToId", question.get("id"));
        verify(runtime, times(1)).run(any(), any());
    }
}
