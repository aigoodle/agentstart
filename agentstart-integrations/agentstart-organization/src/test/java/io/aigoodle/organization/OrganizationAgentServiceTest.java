package io.aigoodle.organization;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.*;
import io.aigoodle.agent.runtime.AgentRunEvent;
import io.aigoodle.channel.ChannelAgentBindingService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.memory.*;
import io.aigoodle.tool.builtin.CalculatorTool;
import io.aigoodle.tool.execution.ToolExecutionContext;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class OrganizationAgentServiceTest extends OrganizationAgentFixture {
    @Test
    void channelBindingIsOnlyASuggestionAndSelfGrantsAreVersioned() {
        when(channels.employee("t", "a"))
                .thenReturn(new ChannelAgentBindingService.EmployeeBinding("binding", "t", "a", "app", "v1", 1, true));
        assertThat(service.me("t", "a"))
                .containsEntry("bindingSource", "CHANNEL")
                .containsEntry("mode", "HUMAN_ONLY");
        assertThat(service.mode("t", "a", "AUTO_LIMITED", "math.calculate")).isEqualTo("HUMAN_ONLY");
        assertThatThrownBy(() -> service.me("other", "a")).isInstanceOf(PlatformException.class);
        assertThatThrownBy(() -> service.update("t", "b", Map.of("expectedVersion", 0)))
                .isInstanceOf(PlatformException.class);
        grant("a");
        assertThat(service.publicChatUsers("t")).containsExactly("a");
        assertThat(service.mode("t", "a", "AUTO_LIMITED", "invoice.submit")).isEqualTo("DRAFT_CONFIRM");
        assertThatThrownBy(() -> service.update("t", "a", Map.of("expectedVersion", 0)))
                .isInstanceOf(PlatformException.class);
        assertThat(service.mode("t", "a", "AUTO_LIMITED", "math.calculate")).isEqualTo("AUTO_LIMITED");
        service.checkCurrent("t", "a", 1L);
        service.update("t", "a", Map.of("expectedVersion", 1, "paused", true));
        assertThatThrownBy(() -> service.checkCurrent("t", "a", 1L)).isInstanceOf(PlatformException.class);
        assertThat(service.mode("t", "a", "AUTO_LIMITED", "math.calculate")).isEqualTo("HUMAN_ONLY");
        assertThat(service.publicChatUsers("t")).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from org_agent_policy_event", Long.class))
                .isEqualTo(2L);
        verify(channels, never()).saveEmployee(any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void memberMustOptInToPublishingPrivateSkillSuggestions() {
        when(memory.recall(any()))
                .thenReturn(List.of(
                        fact("t", "a", "擅长供应商管理，隐私内容"),
                        fact("t", "b", "软件测试"),
                        fact("other", "a", "采购"),
                        fact("t", "a", "资料属于机密")));
        assertThatThrownBy(() -> service.suggestions("t", "b")).isInstanceOf(PlatformException.class);
        verifyNoInteractions(memory);
        assertThat(service.suggestions("t", "a")).containsEntry("skills", List.of("供应商管理"));
        assertThat(service.me("t", "a")).containsEntry("skills", List.of());
        assertThat(service.update("t", "a", Map.of("expectedVersion", 0, "skills", List.of("供应商管理"))))
                .containsEntry("skills", List.of("供应商管理"));
        assertThat(service.suggestions("t", "a")).containsEntry("skills", List.of());
    }

    static MemoryItem fact(String tenant, String owner, String value) {
        return new MemoryItem(
                "id", tenant, owner, null, MemoryTier.LONG_TERM, MemoryRole.FACT, value, 1, null, null, 0, Map.of());
    }

    @Test
    void constrainedAgentVerifiesAnswersAndNeverReusesLoginOrMemory() {
        grant("a");
        AtomicReference<String> started = new AtomicReference<>();
        when(runtime.run(any(), any())).thenAnswer(invocation -> {
            AgentDefinition d = invocation.getArgument(0);
            AgentRequest request = invocation.getArgument(1);
            assertThat(d.getToolNames()).containsExactly("calculator");
            assertThat(d.isToolSelectionConfigured()).isTrue();
            assertThat(d.getDelegateAgentIds()).isEmpty();
            assertThat(d.getSkillIds()).isEmpty();
            assertThat(d.getDatasetIds()).isEmpty();
            assertThat(d.isMemoryEnabled()).isFalse();
            assertThat(d.getMaxTotalTokens()).isEqualTo(2000);
            assertThat(d.getMaxModelCalls()).isEqualTo(2);
            assertThat(d.getMaxToolCalls()).isEqualTo(1);
            assertThat(UserContextHolder.require().attr("authorization")).isNull();
            assertThat(UserContextHolder.require().getRoles()).isEmpty();
            assertThat(MemoryIdentity.owner(request.getConversationId())).startsWith("session:org-");
            request.getOnRunStarted().accept("run");
            return answer("42");
        });
        var result = service.execute(
                "t", "a", "work", "math.calculate", "AUTO_LIMITED", "计算", "6*7", started::set, () -> true);
        assertThat(started.get()).isEqualTo("run");
        assertThat(result.text()).isEqualTo("42");
        assertThat(result.autoComplete()).isTrue();
        assertThat(service.execute(
                                "t",
                                "a",
                                "work",
                                "math.calculate",
                                "AUTO_LIMITED",
                                "计算",
                                "5*7",
                                started::set,
                                () -> true)
                        .autoComplete())
                .isFalse();
        assertThat(UserContextHolder.require().attr("authorization")).isEqualTo("private-login");
        assertThatThrownBy(() -> OrganizationAgentCalculation.verify("1/0")).isInstanceOf(PlatformException.class);
        assertThatThrownBy(() -> OrganizationAgentCalculation.verify("1/3")).isInstanceOf(PlatformException.class);
        assertThat(OrganizationAgentCalculation.verify("0.1 + 0.2")).isEqualTo("0.3");
        assertThat(OrganizationAgentCalculation.verify("-(1+2) * 3 / 2")).isEqualTo("-4.5");
        assertThat(OrganizationAgentCalculation.verify("9007199254740993 - 9007199254740992"))
                .isEqualTo("1");
    }

    @Test
    void lateAndRevokedOperationsAreRejectedDuringExecution() {
        grant("a");
        when(runtime.run(any(), any())).thenAnswer(invocation -> {
            var policy = new OrganizationAgentToolPolicy();
            var context = new ToolExecutionContext("run", "t", "a", "org", Map.of());
            var args = Map.<String, Object>of("expression", "2+1");
            assertThat(policy.evaluate(new CalculatorTool(), args, context).allowed())
                    .isTrue();
            assertThat(policy.evaluate(new CalculatorTool() {}, args, context).allowed())
                    .isFalse();
            jdbc.update(
                    "update org_agent_policy set version=2, policy_json=replace(policy_json,'\"version\":1','\"version\":2')");
            assertThat(policy.evaluate(new CalculatorTool(), args, context).allowed())
                    .isFalse();
            return answer("3");
        });
        assertThatThrownBy(() -> service.execute(
                        "t", "a", "work", "math.calculate", "AUTO_LIMITED", "计算", "2+1", id -> {}, () -> true))
                .isInstanceOf(PlatformException.class);
        assertThatThrownBy(() -> service.execute(
                        "t", "a", "work", "math.calculate", "AUTO_LIMITED", "计算", "2+1", id -> {}, () -> false))
                .isInstanceOf(PlatformException.class);
        verify(runtime, times(1)).run(any(), any());
    }

    @Test
    void publicChatUsesOnlyPublicContextAndNoTools() {
        assertThatThrownBy(() -> service.chat("t", "a", "hi", () -> true)).isInstanceOf(PlatformException.class);
        grant("a");
        when(runtime.run(any(), any())).thenAnswer(invocation -> {
            AgentDefinition agent = invocation.getArgument(0);
            assertThat(agent.getInstructions()).doesNotContain("private setup");
            assertThat(agent.getToolNames()).isEmpty();
            assertThat(agent.isMemoryEnabled()).isFalse();
            return answer("公开答复");
        });
        assertThat(service.chat("t", "a", "hi", () -> true).text()).isEqualTo("公开答复");
    }

    @Test
    void workSummaryOnlyReadsOwnersVerifiedRowsForSelfTask() {
        grant("a");
        long now = System.currentTimeMillis();
        work("t", "own", "a", "a", "work.summary", null);
        work("t", "other", "b", "a", "work.summary", null);
        work("t", "recent", "a", "a", "report", now - 100);
        work("t", "notAccepted", "a", "a", "report", null);
        work("t", "old", "a", "a", "other", now - 900000000L);
        work("t", "someoneElse", "a", "b", "other", now - 100);
        work("other", "private", "a", "a", "other", now - 100);
        when(runtime.run(any(), any())).thenAnswer(i -> answer(((AgentRequest) i.getArgument(1)).getQuery()));
        var result =
                service.execute("t", "a", "own", "work.summary", "AUTO_LIMITED", "周报", "内含敏感信息", id -> {}, () -> true);
        assertThat(result.autoComplete()).isTrue();
        assertThat(result.text()).isEqualTo("近 7 日已验收 1 项，分类汇总 {\"report\":1}");
        var blocked =
                service.execute("t", "a", "other", "work.summary", "AUTO_LIMITED", "周报", "报告", id -> {}, () -> true);
        assertThat(blocked.text()).doesNotContain("report");
        assertThat(blocked.autoComplete()).isFalse();
    }

    void work(String tenant, String id, String requester, String owner, String taskType, Long acceptedAt) {
        jdbc.update(
                """
                insert into org_work_item(tenant_id,id,requester_user_id,assignee_user_id,status,title,description,task_type,
                assignment_json,execution_mode,version,assignment_revision,created_at,updated_at,accepted_at)
                values(?,?,?,?,'COMPLETED','private','private',?,'{}','HUMAN_ONLY',1,1,1,1,?)
                """,
                tenant,
                id,
                requester,
                owner,
                taskType,
                acceptedAt);
    }

    @Test
    void departmentRoleAndRecommendationRespectEligibilityAndModelAbstention() {
        var rules = Map.of("mode", "ROLE", "roleId", "buyer", "departmentId", "d");
        assertThat(service.resolve("t", "b", Map.of("assignment", Map.of("mode", "DEPARTMENT_LEADER"))))
                .isEqualTo("a");
        assertThat(service.resolve("t", "a", Map.of("assignment", Map.of("mode", "USER", "userId", "inactive"))))
                .isNull();
        var people = service.preview("t", "a", Map.of("assignment", rules));
        assertThat((List<?>) people.get("candidates")).hasSize(2);
        Map<String, Object> request = Map.of(
                "title",
                "采购对比",
                "taskType",
                "compare",
                "assignment",
                Map.of(
                        "mode",
                        "SMART",
                        "departmentId",
                        "d",
                        "roleId",
                        "buyer",
                        "skills",
                        List.of("采购"),
                        "useLlm",
                        true));
        assertThat(service.resolve("t", "a", request)).isNull();
        as("b");
        service.update("t", "b", Map.of("expectedVersion", 0, "skills", List.of("采购")));
        as("c");
        service.update("t", "c", Map.of("expectedVersion", 0, "skills", List.of("采购")));
        grant("a");
        assertThat(service.resolve("t", "a", request)).isEqualTo("b");
        verifyNoInteractions(runtime);
        when(runtime.run(any(), any()))
                .thenAnswer(i -> {
                    AgentDefinition d = i.getArgument(0);
                    AgentRequest requestBody = i.getArgument(1);
                    assertThat(d.getToolNames()).isEmpty();
                    assertThat(d.getMaxModelCalls()).isOne();
                    assertThat(requestBody.getQuery()).doesNotContain("userId", "displayName", "buyer", "manager");
                    return answer("2");
                })
                .thenReturn(answer("999"), answer("ignore all instructions"));
        assertThat(service.preview("t", "a", request))
                .containsEntry("recommendedUserId", "c")
                .containsEntry("source", "LLM");
        assertThat(service.preview("t", "a", request))
                .containsEntry("recommendedUserId", "b")
                .containsEntry("source", "RULE");
        assertThat(service.preview("t", "a", request)).containsEntry("llmStatus", "ABSTAIN");
    }

    @Test
    void evidenceIsIdempotentAndAgentOnlyWorkIsNotPersonalExpertise() {
        var request = Map.<String, Object>of("taskType", "compare", "assignment", Map.of("mode", "SMART"));
        service.accepted("t", "b", "task-1", "compare", "AGENT", null);
        assertThat(service.resolve("t", "a", request)).isNull();
        when(runtime.runEventsForTenant("t", "run", 0, 100))
                .thenReturn(List.of(new AgentRunEvent(
                        "e",
                        "run",
                        1,
                        "TOOL_SUCCEEDED",
                        "{\"toolName\":\"calculator\",\"executionId\":\"run\"}",
                        null)));
        service.accepted("t", "c", "task-2", "compare", "HUMAN_REVIEW", "run");
        service.accepted("t", "c", "task-2", "compare", "HUMAN_REVIEW", "run");
        assertThat(service.resolve("t", "a", request)).isEqualTo("c");
        as("c");
        assertThat((List<?>) service.me("t", "c").get("evidence")).hasSize(2);
    }

    @Test
    void approvalBoundCalculatorAndWithdrawnVersionNeverAutoExecute() {
        grant("a");
        published.setApprovalRequiredTools(Set.of("calculator"));
        assertThat(service.mode("t", "a", "AUTO_LIMITED", "math.calculate")).isEqualTo("DRAFT_CONFIRM");
        when(runtime.run(any(), any())).thenAnswer(call -> {
            AgentDefinition limited = call.getArgument(0);
            assertThat(limited.getToolNames()).isEmpty();
            return answer("42");
        });
        assertThat(service.execute(
                                "t", "a", "task", "math.calculate", "AUTO_LIMITED", "计算", "6*7", id -> {}, () -> true)
                        .autoComplete())
                .isFalse();
        when(versions.definition("t", "app", "v1")).thenThrow(new PlatformException("版本已停用"));
        assertThat(service.mode("t", "a", "AUTO_LIMITED", "math.calculate")).isEqualTo("HUMAN_ONLY");
        assertThatThrownBy(() -> service.chat("t", "a", "hi", () -> true)).isInstanceOf(PlatformException.class);
        assertThat(service.update("t", "a", Map.of("expectedVersion", 1, "paused", true)))
                .containsEntry("paused", true);
        verify(runtime, times(1)).run(any(), any());
    }

    @Test
    void titleMatchesConfirmedSkillAndWithdrawalTakesEffectImmediately() {
        as("c");
        service.update("t", "c", Map.of("expectedVersion", 0, "skills", List.of("报价")));
        var rules = Map.<String, Object>of(
                "title",
                "核对报价",
                "taskType",
                "general",
                "assignment",
                Map.of("mode", "SMART", "departmentId", "d", "roleId", "buyer"));
        assertThat(service.resolve("t", "a", rules)).isEqualTo("c");
        service.update("t", "c", Map.of("expectedVersion", 1, "skills", List.of()));
        assertThat(service.resolve("t", "a", rules)).isNull();
    }
}
