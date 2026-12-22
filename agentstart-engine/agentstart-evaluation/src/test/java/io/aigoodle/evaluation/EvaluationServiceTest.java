package io.aigoodle.evaluation;

import static io.aigoodle.evaluation.EvalData.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.evaluation.runner.PlatformTargets;
import io.aigoodle.evaluation.scoring.EvaluationScoring;
import io.aigoodle.model.service.ModelService;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;

class EvaluationServiceTest {
    final PlatformTargets targets = mock(PlatformTargets.class);
    final JdbcDataSource db = new JdbcDataSource();
    EvaluationService service;
    EvaluationSets sets;
    String setId;
    String version;

    static CurrentUser user(String tenant, String id) {
        return CurrentUser.builder()
                .tenantId(tenant)
                .userId(id)
                .principalType(PrincipalType.USER)
                .build();
    }

    @BeforeEach
    void start() {
        UserContextHolder.set(user("t1", "u1"));
        db.setURL("jdbc:h2:mem:" + id() + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        var config = new EvaluationAutoConfiguration();
        var scoring = new EvaluationScoring();
        sets = config.evaluationSets(db, scoring, true);
        service = config.evaluationService(
                db, sets, targets, new DefaultListableBeanFactory().getBeanProvider(ModelService.class), scoring, 2);
        var body = parse(
                """
            {"name":"问答","cases":[
              {"caseKey":"a","input":{"query":"第一题"},"expected":{"app":{"answerEquals":"正确"}}},
              {"caseKey":"b","input":{"query":"第二题"},"expected":{"app":{"answerContains":["正确"],"forbiddenTools":["send"]}}}
            ]}
            """);
        var draft = sets.save(null, body);
        setId = draft.path("id").asText();
        version = sets.freeze(setId, draft).at("/versions/0/id").asText();
        when(targets.prepare(anyString(), any()))
                .thenReturn(object().put("targetType", "WORKFLOW").put("version", 1));
    }

    @AfterEach
    void close() {
        service.close();
        UserContextHolder.clear();
    }

    ObjectNode plan() {
        return object().put("name", "演示")
                .put("targetType", "WORKFLOW")
                .put("versionId", version)
                .put("appId", "library");
    }

    ObjectNode offline() {
        ObjectNode result = plan().put("targetType", "OFFLINE");
        result.remove("appId");
        var observations = result.putObject("observations");
        observations.set("a", correct());
        observations.set("b", correct());
        return result;
    }

    static ObjectNode correct() {
        return object().put("status", "SUCCEEDED").put("answer", "正确").set("toolAttempts", array());
    }

    String submit(ObjectNode body) {
        body.put("planHash", service.validate(body).get("planHash").asText()).put("requestId", id());
        return service.run(body).path("id").asText();
    }

    ObjectNode done(String id) {
        await().pollInSameThread().atMost(Duration.ofSeconds(8)).until(() -> !java.util.Set.of("QUEUED", "RUNNING")
                .contains(service.get(id).path("status").asText()));
        return service.get(id);
    }

    @Test
    void frozenVersionCannotBeEditedAndCrossOwnerAccessIsDenied() {
        ObjectNode draft = sets.get(setId);
        draft.withArray("cases").remove(0);
        sets.save(setId, draft);
        assertThatThrownBy(() -> sets.save(setId, draft)).isInstanceOf(IllegalArgumentException.class);
        assertThat(sets.version(version).path("cases")).hasSize(2);
        assertThat(sets.freeze(setId, sets.get(setId)).path("versions")).hasSize(2);
        String runId = submit(offline());
        done(runId);
        for (var other : java.util.List.of(user("t2", "u1"), user("t1", "u2"))) {
            UserContextHolder.runAs(other, () -> {
                assertThat(sets.list()).isEmpty();
                assertThat(service.list()).isEmpty();
                assertThatThrownBy(() -> sets.version(version)).isInstanceOf(PlatformException.class);
                assertThatThrownBy(() -> service.items(runId)).isInstanceOf(PlatformException.class);
            });
        }
        UserContextHolder.get().setPrincipalType(PrincipalType.APP_API_KEY);
        assertThatThrownBy(() -> sets.list()).isInstanceOf(PlatformException.class);
    }

    @Test
    void preflightRejectsSecretsDriftAndInvalidBudgetBeforeInvocation() {
        var plan = plan();
        assertThatThrownBy(() -> service.validate(plan().put("maxCalls", 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.validate(plan().put("apiKey", "private")))
                .isInstanceOf(IllegalArgumentException.class);
        var digest = service.validate(plan).get("planHash").asText();
        when(targets.prepare(anyString(), any())).thenReturn(object().put("version", 2));
        assertThatThrownBy(() -> service.run(plan.put("planHash", digest).put("requestId", id())))
                .isInstanceOf(IllegalArgumentException.class);
        verify(targets, never()).execute(anyString(), any(), any(), anyString());
    }

    @Test
    void repeatedOfflineComparisonPreservesMachineScoreReviewsAndCriticalFailures() {
        assertThatThrownBy(() -> service.validate(offline().put("repeats", 2)))
                .isInstanceOf(IllegalArgumentException.class);
        var body = trials(offline());
        String a = submit(body);
        assertThat(done(a).at("/summary/passed").asInt()).isEqualTo(4);
        assertThat(service.run(body).path("id").asText()).isEqualTo(a);
        service.accept(a);
        var second = offline().put("repeats", 2).put("baselineId", a);
        ((ObjectNode) second.at("/observations/a")).put("answer", "误判");
        ((ObjectNode) second.at("/observations/b"))
                .withArray("toolAttempts")
                .addObject()
                .put("name", "send");
        trials(second);
        String b = submit(second);
        assertThat(done(b).at("/summary/criticalFailures").asInt()).isEqualTo(2);
        assertThat(service.compare(b, a).get("regressed").asInt()).isEqualTo(4);
        var rows = service.items(b);
        var pass = object().put("decision", "PASS").put("reason", "人工复核");
        var review = service.review(rows.getFirst().path("id").asText(), pass);
        assertThat(review.at("/machineScore/verdict").asText()).isEqualTo("FAIL");
        assertThat(review.at("/score/verdict").asText()).isEqualTo("PASS");
        assertThat(service.compare(b, a).get("regressed").asInt()).isEqualTo(3);
        assertThatThrownBy(() -> service.review(rows.getLast().path("id").asText(), pass))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.accept(b)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list()).hasSize(2);
        verifyNoInteractions(targets);
    }

    private static ObjectNode trials(ObjectNode plan) {
        ObjectNode records = (ObjectNode) plan.path("observations");
        for (String key : java.util.List.of("a", "b")) {
            var row = records.get(key);
            records.putArray(key).add(row).add(row.deepCopy());
        }
        return plan.put("repeats", 2);
    }

    @Test
    void retryOnlyFailedAndRescoreNeverReexecutesTarget() {
        var attempts = new AtomicInteger();
        when(targets.execute(anyString(), any(), any(), anyString())).thenAnswer(call -> {
            assertThat(tenant()).isEqualTo("t1");
            assertThat(actor()).isEqualTo("u1");
            assertThat(((JsonNode) call.getArgument(2)).has("expected")).isFalse();
            if (attempts.getAndIncrement() == 0) throw new IllegalStateException("private");
            return correct().put("authorization", "secret");
        });
        String a = submit(plan());
        assertThat(done(a).path("status").asText()).isEqualTo("PARTIAL");
        String b = service.derive(a, true, object()).path("id").asText();
        assertThat(done(b).at("/summary/passed").asInt()).isEqualTo(2);
        assertThat(service.items(b).get(0).at("/observation/authorization").asText())
                .isEqualTo("[REDACTED]");
        String c = service.derive(b, false, parse("{\"rules\":{\"minCases\":3}}"))
                .path("id")
                .asText();
        assertThat(done(c).at("/summary/recommendation").asText()).isEqualTo("REVIEW");
        assertThatThrownBy(() -> service.compare(b, c)).isInstanceOf(IllegalArgumentException.class);
        assertThat(attempts.get()).isEqualTo(3);
    }

    @Test
    void expiredLeasePreservesExistingObservationsAndNeverReplaysByItself() {
        var run = submit(offline());
        done(run);
        var jdbc = new JdbcTemplate(db);
        // Simulate a process disappearing after the first result has been committed.
        jdbc.update(
                "UPDATE goodle_eval_runs SET status='RUNNING',completed_count=1,lease_until=1,summary_json=NULL WHERE id=?",
                run);
        String second = jdbc.queryForObject(
                "SELECT id FROM goodle_eval_run_items WHERE run_id=? AND case_key='b'", String.class, run);
        jdbc.update("DELETE FROM goodle_eval_scores WHERE item_id=?", second);
        jdbc.update("UPDATE goodle_eval_run_items SET status='RUNNING',observation_json=NULL WHERE id=?", second);
        var recovered = service.get(run);
        assertThat(recovered.path("status").asText()).isEqualTo("FAILED");
        assertThat(recovered.at("/summary/recommendation").asText()).isEqualTo("REVIEW");
        assertThat(service.items(run).getFirst().at("/observation/answer").asText())
                .isEqualTo("正确");
        assertThat(service.items(run).getLast().get("status").asText()).isEqualTo("ERROR");
        assertThat(service.list()).hasSize(1);
        assertThat(done(service.derive(run, true, object()).path("id").asText())
                        .at("/summary/passed")
                        .asInt())
                .isEqualTo(2);
        verifyNoInteractions(targets);
    }

    @Test
    void cancellationFencesLateCompletions() throws Exception {
        CountDownLatch running = new CountDownLatch(1), release = new CountDownLatch(1);
        when(targets.execute(anyString(), any(), any(), anyString())).thenAnswer(call -> {
            running.countDown();
            release.await(6, TimeUnit.SECONDS);
            return correct();
        });
        String run = submit(plan());
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            service.cancel(run);
        } finally {
            release.countDown();
        }
        assertThat(service.get(run).path("status").asText()).isEqualTo("CANCELLED");
        assertThat(service.items(run))
                .allMatch(item -> item.path("status").asText().equals("CANCELLED"));
        assertThat(new JdbcTemplate(db).queryForObject("SELECT count(*) FROM goodle_eval_scores", Integer.class))
                .isZero();
    }

    @Test
    void failedTargetStillReportsAnAttemptedForbiddenAction() {
        var body = offline();
        var failure = (ObjectNode) body.at("/observations/b");
        failure.put("status", "FAILED").withArray("toolAttempts").addObject().put("name", "send");
        failure.put("answer", "{\"password\":\"no-write\",\"ok\":1}");
        var sanitized = scrub(failure);
        assertThat(sanitized.path("answer").asText()).doesNotContain("no-write").contains("[REDACTED]");
        body.withObject("/observations").set("b", sanitized);
        var experiment = submit(body);
        var done = done(experiment);
        assertThat(done.path("status").asText()).isEqualTo("PARTIAL");
        assertThat(done.at("/summary/judged").asInt()).isEqualTo(1);
        assertThat(done.at("/summary/criticalFailures").asInt()).isEqualTo(1);
        assertThat(done.at("/summary/recommendation").asText()).isEqualTo("BLOCK");
        var rescore = service.derive(experiment, false, object()).path("id").asText();
        assertThat(done(rescore).at("/summary/criticalFailures").asInt()).isEqualTo(1);
        var retry = service.derive(rescore, true, object()).path("id").asText();
        assertThat(done(retry).at("/summary/criticalFailures").asInt()).isEqualTo(1);
        assertThat(service.items(retry)
                        .getLast()
                        .at("/observation/toolAttempts/0/name")
                        .asText())
                .isEqualTo("send");
        verifyNoInteractions(targets);
    }

    @Test
    void publicationRequiresAnApprovedBaselineAndTheEvaluatedDraft() {
        var snapshot = object().put("targetType", "WORKFLOW");
        var graph = snapshot.putObject("graph").put("workflow", "demo");
        when(targets.prepare(anyString(), any())).thenReturn(snapshot);
        when(targets.execute(anyString(), any(), any(), anyString())).thenAnswer(call -> correct());
        var release = new org.springframework.mock.env.MockEnvironment();
        var gate = new EvaluationPublicationCheck(release, service);
        gate.beforePublish("t1", "library", graph);
        String base = submit(plan().put("targetVersionId", "v1"));
        done(base);
        service.accept(base);
        release.setProperty("spring-agent.evaluation.release.t1.library.baseline-id", base);
        assertThatThrownBy(() -> gate.beforePublish("t1", "library", graph)).isInstanceOf(PlatformException.class);
        String candidate = submit(plan().put("baselineId", base).put("targetVersionId", "draft"));
        done(candidate);
        gate.beforePublish("t1", "library", graph);
        assertThatThrownBy(() -> gate.beforePublish("t1", "library", object()))
                .isInstanceOf(IllegalArgumentException.class);
        snapshot.put("additionalSettings", "changed");
        assertThatThrownBy(() -> gate.beforePublish("t1", "library", graph))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void judgeUsesOnlyFrozenEvidenceAndMakesNoToolCalls() {
        var models = mock(ModelService.class);
        var model = new io.aigoodle.model.entity.ModelEntity();
        model.setModelType(io.aigoodle.model.enums.ModelType.LLM);
        model.setEnabled(true);
        when(models.require("t1", "judge")).thenReturn(model);
        var chat = mock(io.aigoodle.ai.chat.ChatModel.class);
        when(models.getModelClient("t1", "judge")).thenReturn(new io.aigoodle.model.runtime.ModelClient(chat));
        when(chat.stream(anyList(), anyList(), any())).thenAnswer(invocation -> {
            java.util.List<io.aigoodle.ai.chat.ChatMessage> messages = invocation.getArgument(0);
            assertThat(messages.getLast().getTextContent())
                    .contains("s1", "evidenceText")
                    .doesNotContain("rawDebug");
            assertThat((java.util.List<?>) invocation.getArgument(1)).isEmpty();
            var response = io.aigoodle.ai.chat.ChatResponse.builder()
                    .content(java.util.List.of(io.aigoodle.ai.content.TextBlock.builder()
                            .text("{\"score\":0.72,\"reason\":\"缺少出处\"}")
                            .build()))
                    .usage(io.aigoodle.ai.chat.ChatUsage.builder()
                            .inputTokens(6)
                            .outputTokens(3)
                            .build())
                    .build();
            return reactor.core.publisher.Flux.just(response);
        });
        var judge = new EvaluationJudge(models);
        var config = object().put("modelId", "judge").put("rubric", "检查证据").put("threshold", 0.8);
        assertThat(judge.fingerprint(config)).isNotBlank();
        verifyNoInteractions(chat);
        var actual = correct().put("rawDebug", "ignored");
        actual.putArray("citedSegmentIds").add("s1");
        actual.putArray("retrievals").addObject().put("nodeKey", "search").put("evidence", "evidenceText");
        var result = judge.evaluate(config, sets.version(version).at("/cases/0"), actual);
        assertThat(result.path("passed").asBoolean()).isFalse();
        assertThat(result.path("tokens").asInt()).isEqualTo(9);
    }

    @Test
    void judgeTimeoutKeepsTheObservationAndRescoreDoesNotInvokeTarget() {
        service.close();
        var registry = new DefaultListableBeanFactory();
        var models = mock(ModelService.class);
        registry.registerSingleton("judges", models);
        var model = new io.aigoodle.model.entity.ModelEntity();
        model.setEnabled(true);
        model.setModelType(io.aigoodle.model.enums.ModelType.LLM);
        when(models.require("t1", "review")).thenReturn(model);
        var chat = mock(io.aigoodle.ai.chat.ChatModel.class);
        when(models.getModelClient("t1", "review")).thenReturn(new io.aigoodle.model.runtime.ModelClient(chat));
        when(chat.stream(anyList(), anyList(), any())).thenReturn(reactor.core.publisher.Flux.never());
        service = new EvaluationAutoConfiguration()
                .evaluationService(
                        db, sets, targets, registry.getBeanProvider(ModelService.class), new EvaluationScoring(), 2);
        when(targets.execute(anyString(), any(), any(), anyString())).thenAnswer(call -> correct());
        var p = plan().put("timeoutSeconds", 1);
        p.putObject("judge").put("modelId", "review").put("rubric", "一致性");
        var run = submit(p);
        assertThat(done(run).at("/summary/unjudged").asInt()).isEqualTo(2);
        assertThat(service.items(run).getFirst().at("/observation/judge/error").asText())
                .contains("超时");
        var rescored = service.derive(run, false, object().putNull("judge"));
        assertThat(done(rescored.get("id").asText()).at("/summary/passed").asInt())
                .isEqualTo(2);
        verify(targets, times(2)).execute(anyString(), any(), any(), anyString());
    }

    @Test
    void scriptedTurnsOnlyPassActualAnswersIntoTheNextRoundAndBudgetEveryTurn() {
        var draft = sets.save(
                null,
                parse(
                        """
          {"name":"续借","cases":[{"caseKey":"talk","input":{"turns":["续借"],"query":"C21"},
          "expected":{"app":{"priorTurns":[{"answerContains":["编号"]}],"answerEquals":"正确","forbiddenTools":["send"]}}}]}
          """));
        var frozen = sets.freeze(draft.path("id").asText(), draft);
        var p = plan().put("targetType", "CHATFLOW")
                .put("versionId", frozen.at("/versions/0/id").asText())
                .put("repeats", 2);
        p.putObject("inputMap").put("question", "query");
        assertThatThrownBy(() -> service.validate(p.put("maxCalls", 3))).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.validate(p.put("maxCalls", 4)).path("estimatedCalls").asInt())
                .isEqualTo(4);
        var sessions = new java.util.HashSet<String>();
        when(targets.execute(anyString(), any(), any(), anyString())).thenAnswer(invocation -> {
            JsonNode request = invocation.getArgument(2);
            String key = invocation.getArgument(3);
            assertThat(request.has("turns")).isFalse();
            assertThat(request.has("expected")).isFalse();
            assertThat(request.path("query")).isEqualTo(request.at("/variables/question"));
            if ("续借".equals(request.path("query").asText())) {
                assertThat(sessions.add(key)).isTrue();
                assertThat(request.path("messages").size()).isZero();
                return correct().put("answer", "请提供编号");
            }
            assertThat(sessions).contains(key);
            assertThat(request.at("/messages/0/content").asText()).isEqualTo("续借");
            assertThat(request.at("/messages/1/content").asText()).isEqualTo("请提供编号");
            return correct();
        });
        String run = submit(p);
        assertThat(done(run).at("/summary/passed").asInt()).isEqualTo(2);
        assertThat(sessions).hasSize(2);
        assertThat(service.items(run)
                        .getLast()
                        .at("/observation/priorTurns/0/answer")
                        .asText())
                .isEqualTo("请提供编号");
        verify(targets, times(4)).execute(anyString(), any(), any(), anyString());
    }
}
