package io.aigoodle.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.server.support.FakeEmbeddingProvider;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        classes = GoodleServerApplication.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:evalretrieval;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
            "spring.datasource.driver-class-name=org.h2.Driver",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "spring.sql.init.continue-on-error=false",
            "spring-agent.model.encryption-secret=eval-retrieval-isolated",
            "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/eval-retrieval-${random.uuid}",
            "spring-agent.demo.enabled=true",
            "management.health.redis.enabled=false"
        })
@Import(FakeEmbeddingProvider.class)
@AutoConfigureWebTestClient
class EvaluationRetrievalIntegrationTest {
    @Autowired
    WebTestClient client;

    @Test
    void evaluatesLiveIndexWithoutWritingHitHistoryAndRejectsStalePlans() {
        String model = post(
                        "/models",
                        """
                {"providerName":"fake","modelName":"hash-embed","modelType":"TEXT_EMBEDDING","credentials":{"dimensions":256}}
                """)
                .get("id")
                .asText();
        String dataset = post(
                        "/datasets",
                        """
                {"name":"Library retrieval","indexingTechnique":"HIGH_QUALITY"}
                """)
                .get("id")
                .asText();
        String path = "/datasets/" + dataset;
        request(HttpMethod.PUT, path, "{\"embeddingModelId\":\"" + model + "\"}");
        String document = post(
                        path + "/documents/text",
                        """
                {"name":"Loan rules","text":"library loan renewal"}
                """)
                .get("id")
                .asText();
        String segments = path + "/documents/" + document + "/segments";
        String segment = get(segments).at("/0/id").asText();
        assertThat(segment).isNotBlank();

        post(path + "/retrieve", "{\"query\":\"library\",\"topK\":1}");
        String history = path + "/hit-testing/history";
        JsonNode before = get(history);
        assertThat(before.size()).isOne();

        String set = post(
                        "/eval/sets",
                        """
                {"name":"Library","cases":[
                  {"caseKey":"loans","input":{"query":"library loan renewal"},
                   "expected":{"retrieval":{"mode":"ANSWERABLE","evidenceIds":["%s"]}}},
                  {"caseKey":"parking","input":{"query":"parking permit"},
                   "expected":{"retrieval":{"mode":"UNANSWERABLE"}}}]}
                """
                                .formatted(segment))
                .get("id")
                .asText();
        String version = post("/eval/sets/" + set + "/versions", "{\"revision\":1}")
                .at("/versions/0/id")
                .asText();
        var plan = JsonUtils.mapper()
                .createObjectNode()
                .put("name", "Library evaluation")
                .put("targetType", "RAG")
                .put("datasetId", dataset)
                .put("versionId", version)
                .put("topK", 1);
        ObjectNode policy = JsonUtils.mapper().valueToTree(RagPolicy.defaults());
        policy.withObject("/retrieval").put("scoreThreshold", 0.95);
        plan.set("policy", policy);
        var preview = post("/eval/plans/validate", plan.toString());
        assertThat(preview.path("plannedCount").asInt()).isEqualTo(2);
        String hash = preview.get("planHash").asText();
        String run = post("/eval/runs", submission(plan, hash)).get("id").asText();
        String runPath = "/eval/runs/" + run;
        var result = await().atMost(Duration.ofSeconds(15))
                .until(() -> get(runPath), row -> !Set.of("QUEUED", "RUNNING")
                        .contains(row.path("status").asText()));
        assertThat(result.path("status").asText()).as(result.toString()).isEqualTo("COMPLETED");
        assertThat(result.at("/summary/passed").asInt()).as(result.toString()).isEqualTo(2);
        assertThat(result.at("/summary/metrics/recallAtK").asDouble()).isEqualTo(1);
        assertThat(result.at("/summary/metrics/noAnswerRejectionRate").asDouble())
                .isEqualTo(1);
        assertThat(result.at("/summary/metrics/falseRetrievalRate").asDouble(-1))
                .isZero();
        var items = get(runPath + "/items");
        assertThat(items.at("/0/observation/retrieved/0").asText()).isEqualTo(segment);
        assertThat(items.at("/0/observation/evidence/0/documentId").asText()).isEqualTo(document);
        assertThat(items.at("/0/observation/evidence/0/datasetId").asText()).isEqualTo(dataset);
        assertThat(items.at("/1/observation/retrieved"))
                .isEqualTo(JsonUtils.mapper().createArrayNode());
        assertThat(get(history)).isEqualTo(before);

        // A new segment changes the index fingerprint while the original evidence ID stays valid.
        post(segments, "{\"content\":\"library opening hours\"}");
        assertThat(post("/eval/plans/validate", plan.toString()).get("planHash").asText())
                .isNotEqualTo(hash);
        assertInvalid("/eval/runs", submission(plan, hash), "评测计划已变化");

        // Fresh validation also rejects a disabled label, even when the index still has other content.
        request(HttpMethod.PUT, segments + "/" + segment + "/enabled", "{\"enabled\":false}");
        assertInvalid("/eval/plans/validate", plan.toString(), segment);
        assertThat(get("/eval/runs").size()).isOne();
        assertThat(get(history)).isEqualTo(before);
    }

    private void assertInvalid(String path, String data, String reason) {
        client.post()
                .uri("/agent-start" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(data)
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("bad_request")
                .jsonPath("$.message")
                .value(String.class, message -> assertThat(message).contains(reason));
    }

    private static String submission(ObjectNode plan, String hash) {
        return plan.deepCopy()
                .put("requestId", UUID.randomUUID().toString())
                .put("planHash", hash)
                .toString();
    }

    private JsonNode get(String path) {
        return request(HttpMethod.GET, path, null);
    }

    private JsonNode post(String path, String data) {
        return request(HttpMethod.POST, path, data);
    }

    private JsonNode request(HttpMethod method, String path, String data) {
        var req = client.method(method).uri("/agent-start" + path).contentType(MediaType.APPLICATION_JSON);
        var response = (data == null ? req : req.bodyValue(data))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult();
        var json = JsonUtils.readTree(response.getResponseBody());
        assertThat(json.get("code").asText()).as(json.toString()).isEqualTo("ok");
        return json.get("data");
    }
}
