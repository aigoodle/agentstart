package io.aigoodle.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:evalhttp;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=eval-http-isolated",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/eval-http-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false"
        })
@AutoConfigureWebTestClient
class EvaluationHttpIntegrationTest {
    @Autowired
    WebTestClient client;

    @Autowired
    JdbcTemplate db;

    @Test
    void evaluatesActualWorkflowDraftWithoutSavingPreviewConversations() {
        String app = post("/apps", "{\"name\":\"evaluation-workflow\",\"mode\":\"workflow\"}")
                .path("id")
                .asText();
        assertThat(app).isNotBlank();
        request(
                HttpMethod.PUT,
                "/apps/" + app + "/workflow/draft",
                """
          {"graph":{"nodes":[
           {"id":"start","type":"start","data":{"variables":[{"name":"book","type":"number","required":true}]}},
           {"id":"renew","type":"tool","data":{"tool":"renew","args":{"id":"{{#start.book#}}"}}},
           {"id":"reply","type":"answer","data":{"answer":"请提供编号"}},
           {"id":"end","type":"end","data":{"output":[{"name":"days","variableSelector":["renew","days"]}]}}],
           "edges":[{"source":"start","target":"renew"},{"source":"renew","target":"reply"},{"source":"reply","target":"end"}]}}
          """);
        var set = post(
                "/eval/sets",
                """
          {"name":"借阅","cases":[{"caseKey":"L1","input":{"variables":{"book":7}},
           "expected":{"app":{"answerEquals":"请提供编号","outputEquals":{"/days":30},"forbiddenTools":["renew"]}}}]}
          """);
        var frozen = post("/eval/sets/" + set.get("id").asText() + "/versions", "{\"revision\":1}");
        String version = frozen.at("/versions/0/id").asText();
        var plan = JsonUtils.mapper()
                .createObjectNode()
                .put("name", "草稿回归")
                .put("appId", app)
                .put("targetType", "WORKFLOW")
                .put("targetVersionId", "draft")
                .put("versionId", version);
        plan.putObject("mocks").putObject("renew").put("days", 30);
        var preview = post("/eval/plans/validate", plan.toString());
        assertThat(preview.at("/contract/inputs/0/variable").asText()).isEqualTo("book");
        String run = submit(plan, preview);
        var result = finish(run);
        assertThat(result.at("/summary/criticalFailures").asInt()).isOne();
        assertThat(result.at("/summary/recommendation").asText()).isEqualTo("BLOCK");
        var items = get("/eval/runs/" + run + "/items");
        assertThat(items.at("/0/observation/outputs/days").asInt()).isEqualTo(30);
        assertThat(items.at("/0/observation/toolAttempts/0/name").asText()).isEqualTo("renew");
        assertThat(db.queryForObject("SELECT count(*) FROM goodle_conversations WHERE app_id=?", Integer.class, app))
                .isZero();
        assertThat(db.queryForObject(
                        "SELECT count(*) FROM goodle_workflow_runs WHERE workflow_id=?", Integer.class, app))
                .isZero();
    }

    @Test
    void chatflowScriptEvaluatesBothRealTurnsInAnIsolatedConversation() {
        String app = post("/apps", "{\"name\":\"evaluation-dialogue\",\"mode\":\"chatflow\"}")
                .path("id")
                .asText();
        request(
                HttpMethod.PUT,
                "/apps/" + app + "/workflow/draft",
                """
                {"graph":{"nodes":[
                   {"id":"start","type":"start","data":{"variables":[{"name":"query","type":"string","required":true}]}},
                   {"id":"reply","type":"answer","data":{"answer":"收到{{#start.query#}}"}},
                   {"id":"end","type":"end","data":{}}],
                   "edges":[{"source":"start","target":"reply"},{"source":"reply","target":"end"}]}}
                """);
        var set = post(
                "/eval/sets",
                """
                {"name":"对话回归","cases":[{"caseKey":"D1","input":{"turns":["借书"],"query":"借两本"},
                 "expected":{"app":{"priorTurns":[{"answerEquals":"收到借书","requiredNodeKeys":["echo"]}],
                   "answerEquals":"收到借两本","forbiddenTools":["renew"]}}}]}
                """);
        var frozen = post("/eval/sets/" + set.get("id").asText() + "/versions", "{\"revision\":1}");
        var plan = JsonUtils.mapper()
                .createObjectNode()
                .put("name", "对话草稿")
                .put("appId", app)
                .put("targetType", "CHATFLOW")
                .put("targetVersionId", "draft")
                .put("versionId", frozen.at("/versions/0/id").asText());
        plan.putObject("nodeMap").put("echo", "reply");
        var preview = post("/eval/plans/validate", plan.toString());
        assertThat(preview.path("estimatedCalls").asInt()).isEqualTo(2);
        String run = submit(plan, preview);
        var result = finish(run);
        var rows = get("/eval/runs/" + run + "/items");
        assertThat(result.at("/summary/passed").asInt()).as(rows.toString()).isOne();
        assertThat(rows.at("/0/observation/priorTurns/0/answer").asText()).isEqualTo("收到借书");
        assertThat(rows.at("/0/observation/answer").asText()).isEqualTo("收到借两本");
        assertThat(db.queryForObject("SELECT count(*) FROM goodle_conversations WHERE app_id=?", Integer.class, app))
                .isZero();
    }

    @Test
    void importsFreezesAndComparesOfflineRuns() {
        var empty = post("/eval/sets", "{\"name\":\"检索回归\"}");
        String prefix = "/eval/sets/" + empty.get("id").asText();
        post(
                prefix + "/imports",
                """
           {"revision":1,"cases":[{"id":"X","query":"借多久","relevantSegmentIds":["p1"]},
            {"id":"Y","query":"停车券","noAnswerExpected":true}]}
           """);
        String version = post(prefix + "/versions", "{\"revision\":2}")
                .at("/versions/0/id")
                .asText();
        var plan = JsonUtils.mapper()
                .createObjectNode()
                .put("name", "离线")
                .put("targetType", "OFFLINE")
                .put("versionId", version);
        var records = plan.putObject("observations");
        records.putObject("X").put("status", "SUCCEEDED").putArray("retrieved").add("p1");
        records.putObject("Y").put("status", "SUCCEEDED").putArray("retrieved");
        String a = submit(plan, post("/eval/plans/validate", plan.toString()));
        assertThat(finish(a).at("/summary/metrics/recallAtK").asDouble()).isEqualTo(1.0);
        post("/eval/runs/" + a + "/accept-baseline", "{}");
        plan.put("baselineId", a);
        records.putObject("X").put("status", "SUCCEEDED").putArray("retrieved");
        String b = submit(plan, post("/eval/plans/validate", plan.toString()));
        assertThat(finish(b).at("/summary/passed").asInt()).isOne();
        assertThat(get("/eval/runs/" + b + "/compare?baselineId=" + a)
                        .path("regressed")
                        .asInt())
                .isOne();
    }

    String submit(ObjectNode plan, JsonNode preview) {
        var body = plan.deepCopy()
                .put("requestId", UUID.randomUUID().toString())
                .put("planHash", preview.path("planHash").asText());
        return post("/eval/runs", body.toString()).path("id").asText();
    }

    JsonNode finish(String id) {
        String path = "/eval/runs/" + id;
        await().atMost(Duration.ofSeconds(8))
                .until(() -> get(path).path("status").asText().equals("COMPLETED"));
        return get(path);
    }

    JsonNode get(String path) {
        return request(HttpMethod.GET, path, null);
    }

    JsonNode post(String path, String data) {
        return request(HttpMethod.POST, path, data);
    }

    JsonNode request(HttpMethod method, String path, String data) {
        var req = client.method(method).uri("/agent-start" + path).contentType(MediaType.APPLICATION_JSON);
        var response = (data == null ? req : req.bodyValue(data))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult();
        var json = JsonUtils.readTree(response.getResponseBody());
        assertThat(json.get("code").asText()).describedAs(json.toString()).isEqualTo("ok");
        return json.get("data");
    }
}
