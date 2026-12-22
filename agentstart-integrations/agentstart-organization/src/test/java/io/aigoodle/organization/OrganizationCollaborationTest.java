package io.aigoodle.organization;

import static io.aigoodle.organization.OrganizationSupport.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.common.exception.PlatformException;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class OrganizationCollaborationTest extends OrganizationAgentFixture {
    private OrganizationWork work;
    private OrganizationWorker worker;
    private OrganizationStore store;
    private OrganizationMessages messages;
    private String chat;

    @BeforeEach
    void setupRoom() {
        store = new OrganizationStore(
                jdbc, new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())));
        organization = spy(organization);
        messages = new OrganizationMessages(store, organization, service);
        work = new OrganizationWork(store, organization, messages, service, () -> {
            throw new AssertionError();
        });
        worker = new OrganizationWorker(store, organization, messages, work, service);
        chat = (String) messages.create(
                        "t",
                        "x",
                        fields("type", "GROUP", "name", "补货", "memberIds", List.of("b", "c"), "clientRequestId", uid()))
                .get("id");
    }

    private String task(String mode) {
        var created = work.create(
                "t",
                "x",
                fields(
                        "title",
                        "补货",
                        "taskType",
                        "quote",
                        "description",
                        "比价",
                        "conversationId",
                        chat,
                        "assignment",
                        Map.of("mode", "USER", "userId", "b", "roleId", "buyer"),
                        "execution",
                        Map.of("mode", mode),
                        "clientRequestId",
                        uid()));
        return (String) created.get("id");
    }

    @Test
    void escalationAddsOneSupervisorButNeverSharesDraftOrCreatesDuplicateCards() {
        String id = task("HUMAN_ONLY");
        var version = work.load("t", id, false).version;
        work.draft("t", "b", id, fields("draft", "保密草稿", "expectedVersion", version, "assignmentRevision", 1));
        assertThatThrownBy(() -> work.detail("t", "a", id)).isInstanceOf(PlatformException.class);
        jdbc.update("UPDATE org_work_item SET remind_at=1,escalate_at=2 WHERE id=?", id);
        work.deadlines();
        work.deadlines();
        var review = work.detail("t", "a", id);
        assertThat(review)
                .containsEntry("supervisorId", "a")
                .containsEntry("version", version)
                .doesNotContainKey("draft");
        assertThat(review.get("events")).asList().hasSize(3);
        assertThat(messages.history("t", "c", chat, null, null, 50)).hasSize(1);
        assertThatThrownBy(() -> work.detail("t", "c", id)).isInstanceOf(PlatformException.class);
        assertThat(Objects.toString(store.events("t", "a", 0)))
                .contains("ESCALATED")
                .doesNotContain("保密草稿");
        jdbc.update("UPDATE org_work_item SET due_at=1 WHERE id=?", id);
        work.deadlines();
        assertThat(work.detail("t", "b", id)).containsEntry("status", "EXPIRED").doesNotContainKey("draft");
    }

    @Test
    void lossOfEligibilityImmediatelyDeniesAccessAndAllowsFreshAssignment() {
        String id = task("HUMAN_ONLY");
        var original = work.load("t", id, false);
        var revision = fields(
                "expectedVersion", original.version, "assignmentRevision", original.assignmentRevision, "draft", "已失效");
        work.draft("t", "b", id, revision);
        doReturn(organization.member("t", "a")).when(organization).member("t", "b");
        assertThatThrownBy(() -> work.detail("t", "b", id)).isInstanceOf(PlatformException.class);
        assertThatThrownBy(() -> work.draft("t", "b", id, revision)).isInstanceOf(PlatformException.class);
        assertThat(work.list("t", "b", "all")).isEmpty();
        work.reconcile();
        work.reconcile();
        var queued = work.load("t", id, false);
        assertThat(queued.status).isEqualTo("UNASSIGNED");
        assertThat(queued.assignmentRevision).isEqualTo(original.assignmentRevision + 1);
        var move = fields(
                "action",
                "REASSIGN",
                "clientRequestId",
                uid(),
                "expectedVersion",
                queued.version,
                "assignmentRevision",
                queued.assignmentRevision,
                "assigneeUserId",
                "a");
        assertThatThrownBy(() -> work.act("t", "x", id, move)).isInstanceOf(PlatformException.class);
        move.put("assigneeUserId", "c");
        work.act("t", "x", id, move);
        assertThat(work.detail("t", "c", id)).containsEntry("draft", "").containsEntry("status", "ASSIGNED");
    }

    @Test
    void abandonedExecutionDoesNotSpendAgainAndNewPolicyDoesNotInheritOldWork() {
        grant("b");
        String id = task("DRAFT_CONFIRM");
        jdbc.update("UPDATE org_job SET lease_id='lost',lease_until=1 WHERE resource_id=?", id);
        assertThat(worker.runOne()).isTrue();
        assertThat(work.detail("t", "b", id)).containsEntry("status", "NEEDS_ATTENTION");
        String next = task("DRAFT_CONFIRM");
        service.update("t", "b", Map.of("expectedVersion", 1, "skills", List.of("物流")));
        assertThat(worker.runOne()).isTrue();
        assertThat(worker.runOne()).isFalse();
        assertThat(work.detail("t", "b", next)).containsEntry("status", "NEEDS_ATTENTION");
        verifyNoInteractions(runtime);
    }

    @Test
    void groupHistoryAndEventsUseCurrentMembershipAndCommitBoundary() {
        var first = messages.send("t", "x", chat, fields("text", "内部讨论", "clientMessageId", uid()));
        assertThatThrownBy(() -> messages.history("other", "b", chat, null, null, 50))
                .isInstanceOf(PlatformException.class);
        messages.leave("t", "b", chat);
        messages.replace("t", "x", chat, Map.of("memberIds", List.of("b", "c")));
        assertThat(messages.history("t", "b", chat, null, null, 50)).isEmpty();
        assertThatThrownBy(() -> messages.send(
                        "t", "b", chat, fields("replyToId", first.get("id"), "clientMessageId", uid(), "text", "引用")))
                .isInstanceOf(PlatformException.class);
        var events = store.events("t", "b", 0);
        store.tx.executeWithoutResult(tx -> {
            messages.send("t", "c", chat, fields("text", "回滚", "clientMessageId", uid()));
            tx.setRollbackOnly();
        });
        assertThat(store.events("t", "b", 0)).isEqualTo(events);
        var next = messages.send("t", "c", chat, fields("text", "继续", "clientMessageId", uid()));
        assertThat(next.get("seq")).isEqualTo(2L);
        assertThat(messages.list("t", "b").getFirst()).containsEntry("unread", 1L);
        messages.read("t", "b", chat, 2);
        messages.read("t", "b", chat, 1);
        assertThat(store.summary("t", "b").get("unread")).isEqualTo(0L);
    }
}
