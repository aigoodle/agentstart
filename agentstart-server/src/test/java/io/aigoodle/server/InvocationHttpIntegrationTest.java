package io.aigoodle.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.agent.service.AppApiTokenService;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.agent.service.SaveAppRequest;
import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.chat.ChatResponse;
import io.aigoodle.ai.content.TextBlock;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.execution.ConnectorExecutionGateway;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.connector.execution.ConnectorResult;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.runtime.ModelInstance;
import io.aigoodle.model.runtime.ModelInstanceFactory;
import io.aigoodle.model.service.*;
import io.aigoodle.workflow.service.WorkflowService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;

/** Full HTTP, publication, persistence and engine path. Only vendor calls and plugin side effects are replaced. */
@SpringBootTest(classes = GoodleServerApplication.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:invocation;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.sql.init.continue-on-error=false", "spring-agent.model.encryption-secret=invocation-integration-test-secret",
    "spring-agent.telemetry.spool-directory=${java.io.tmpdir}/invocation-http-${random.uuid}",
    "spring-agent.demo.enabled=true", "management.health.redis.enabled=false",
    "spring-agent.channel.backfill-enabled=false", "spring-agent.agentscope.memory.enabled=false"
})
@AutoConfigureWebTestClient
class InvocationHttpIntegrationTest {
    private static final String APP = "/agent-start/internal/apps/by-code/invocation-test";
    @Autowired WebTestClient http;
    @Autowired AppService apps;
    @Autowired AppApiTokenService tokens;
    @Autowired WorkflowService workflows;
    @Autowired ModelService models;
    @Autowired ProviderDefinitionSeeder catalog;
    @Autowired ProviderCredentialService credentials;
    @Autowired ProviderModelSettingsService settings;
    @MockitoBean ModelInstanceFactory factory;
    @MockitoBean ConnectorExecutionGateway gateway;
    @Autowired AgentVersionService versions;
    @MockitoSpyBean AgentRuntimeRegistry runtimes;

    @Test
    void externalTokenAndBothInternalRoutesObserveTheSamePublicationAndDisableSwitch() throws Exception {
        try (var ignored = UserContextHolder.openScope(CurrentUser.builder().tenantId("default").userId("demo-user").build())) {
            var request = SaveAppRequest.builder().tenantId("default").name("空配置验收")
                    .appCode("invocation-empty").mode("chatflow").enableApi(true).build();
            var id = apps.create(request).getId();
            var graph = JsonUtils.mapper().readTree("""
                {"nodes":[{"id":"s","type":"START","data":{"invocation":{"version":1},"variables":[]}},
                  {"id":"end","type":"END","data":{"outputs":{"answer":"done"}}}],"edges":[{"source":"s","target":"end"}]}
                """);
            workflows.save(id,"default","空配置验收","chatflow",graph);
            apps.bindPublishedWorkflow(id,workflows.publishDraft(id,"v1","test").getId());
            String byId = "/agent-start/internal/apps/" + id;
            String byCode = "/agent-start/internal/apps/by-code/invocation-empty";
            var empty = config(byId);
            assertThat(empty.path("mode").asText()).isEqualTo("configured");
            assertThat(empty.path("fields")).isEmpty();
            var token = tokens.create(id,"default","test","app");
            var response = http.get().uri("/agent-start/v1/invocation-config?entry=text-to-video")
                    .headers(headers -> headers.setBearerAuth(token.getToken())).exchange()
                    .expectStatus().isOk().expectHeader().valueEquals("Cache-Control","no-store")
                    .expectBody().returnResult().getResponseBody();
            assertThat(JsonUtils.mapper().readTree(response).path("data")).isEqualTo(empty);
            request.setStatus("disabled");
            apps.update("default",id,request);
            for (var base : List.of(byId,byCode)) {
                http.get().uri(base + "/invocation-config").exchange().expectStatus().isForbidden();
                assertThat(send(base,empty.path("revision").asText(),Map.of(),true,403)).contains("app_unavailable");
            }
            verifyNoInteractions(gateway,factory);
        }
    }

    @Test
    void resumeUsesThePinnedModelAndTypedValuesAfterRepublishing() throws Exception {
        try (var ignored = UserContextHolder.openScope(CurrentUser.builder().tenantId("default").userId("demo-user").build())) {
            catalog.seedProvider("vllm");
            credentials.upsertPrimary("default","vllm",Map.of("apiKey","offline-only","baseUrl","http://127.0.0.1:1/v1"));
            settings.setEnabled("default","vllm","wan2.2-ti2v-5b",ModelType.VIDEO,true);
            var outputs = new CopyOnWriteArrayList<Map<String,Object>>();
            when(gateway.execute(any())).thenAnswer(call -> {
                outputs.add(call.<ConnectorExecutionRequest>getArgument(0).arguments());
                return ConnectorResult.success(Map.of("status","READY"));
            });
            var app = apps.create(SaveAppRequest.builder().tenantId("default").name("恢复验收")
                    .appCode("invocation-wait").mode("workflow").build());
            String graph = """
                {"nodes":[
                  {"id":"s","type":"START","data":{"variables":[
                    {"id":"m","name":"videoModel","type":"string","modelType":"VIDEO","defaultValue":"choice","ui":{"exposed":true,"control":"model"}},
                    {"name":"duration","type":"number","defaultValue":5,"ui":{"exposed":true,"control":"number"}}],
                    "invocation":{"version":1,"modelPolicies":{"m":[{"key":"choice","label":"测试",
                       "ref":{"providerName":"vllm","modelName":"wan2.2-ti2v-5b"}}]}}}},
                  {"id":"wait","type":"HUMAN_INPUT","data":{"inputSchema":{"type":"object","properties":{"answer":{"type":"string"}}}}},
                  {"id":"video","type":"VIDEO_GENERATION","data":{"modelSelector":["s","videoModel"],"prompt":"waves","parameters":{"duration":"{{#s.duration#}}"}}},
                  {"id":"end","type":"END","data":{"outputs":{"answer":"ok"}}}],
                  "edges":[{"source":"s","target":"wait"},{"source":"wait","target":"video"},{"source":"video","target":"end"}]}
                """;
            workflows.save(app.getId(),"default","恢复验收","workflow",JsonUtils.mapper().readTree(graph));
            var v1 = workflows.publishDraft(app.getId(),"v1","test");
            apps.bindPublishedWorkflow(app.getId(),v1.getId());
            assertThat(v1.getOutput()).contains("choice").doesNotContain("wan2.2-ti2v-5b","modelPolicies");
            for (var value : List.of(11, 8.5)) {
                assertThatThrownBy(() -> workflows.run(v1.getId(),Map.of("duration",value),"invocation-rejected"))
                        .isInstanceOf(PlatformException.class).hasMessageContaining("duration");
            }
            var wait = workflows.run(v1.getId(),Map.of("duration",8),"invocation-wait");
            assertThat(wait.getStatus().name()).as(wait.getError()).isEqualTo("WAITING");
            assertThat(outputs).isEmpty();
            var legacy = JsonUtils.mapper().readTree("""
                {"nodes":[{"id":"s","type":"START","data":{}},{"id":"e","type":"END","data":{"outputs":{"answer":"done"}}}],
                 "edges":[{"source":"s","target":"e"}]}
                """);
            workflows.save(app.getId(),"default","恢复验收","workflow",legacy);
            apps.bindPublishedWorkflow(app.getId(),workflows.publishDraft(app.getId(),"legacy","test").getId());
            String base = "/agent-start/internal/apps/"+app.getId();
            assertThat(config(base).path("mode").asText()).isEqualTo("legacy");
            assertThat(send(base,"stale",Map.of(),true,409)).contains("config_changed");
            var resumed = workflows.signal("default",wait.getRunId(),wait.getWaitRequest().resumeToken(),
                    "invocation-event",Map.of("answer","yes")).runResult();
            assertThat(resumed.getStatus().name()).as(resumed.getError()).isEqualTo("SUCCEEDED");
            assertThat(outputs).hasSize(1);
            assertThat(outputs.getFirst().get("model")).isEqualTo(Map.of("providerName","vllm","modelName","wan2.2-ti2v-5b"));
            assertThat(outputs.getFirst().get("parameters")).isEqualTo(Map.of("duration",8));
        }
    }

    @Test
    void standaloneAgentBindsOnlyThePublishedFormAndNeverForwardsPrivateMappings() throws Exception {
        try (var ignored = UserContextHolder.openScope(CurrentUser.builder().tenantId("default").userId("demo-user").build())) {
            catalog.seedProvider("vllm");
            credentials.upsertPrimary("default","vllm",Map.of("apiKey","offline-only","baseUrl","http://127.0.0.1:1/v1"));
            String a = register("agent-a"), b = register("agent-b");
            var form = JsonUtils.mapper().readTree("""
                {"variables":[
                    {"id":"m","name":"writer","label":"写作模型","type":"string","modelType":"LLM","defaultValue":"first","ui":{"exposed":true,"control":"model"}},
                    {"name":"tone","label":"风格","type":"string","defaultValue":"简短","ui":{"exposed":true,"control":"text"}}],
                 "invocation":{"version":1,"modelPolicies":{"m":[
                    {"key":"first","label":"标准","ref":{"modelId":"%s"}},
                    {"key":"second","label":"升级","ref":{"modelId":"%s"}}]}}}
                """.formatted(a,b));
            var agent = apps.create(SaveAppRequest.builder().tenantId("default").name("独立参数验收")
                    .appCode("invocation-agent").mode("agent").modelProvider("vllm").modelName("agent-a")
                    .instructions("请使用{{tone}}风格").userInputForm(form).build());
            versions.publish("default",agent.getId(),"demo-user","v1");
            String base = "/agent-start/internal/apps/by-code/invocation-agent";
            var published = config(base);
            assertThat(published.path("fields")).hasSize(2);
            assertThat(published.toString()).doesNotContain(a,b,"modelPolicies","credential");
            String rev = published.path("revision").asText();
            var selected = new CopyOnWriteArrayList<String>();
            doAnswer(call -> {
                var definition = call.<AgentDefinition>getArgument(0);
                var request = call.<AgentRequest>getArgument(1);
                assertThat(definition.getUserInputFormJson()).isNull();
                assertThat(request.getVariables()).containsEntry("configRevision",rev);
                selected.add(definition.getModelName() + "/" + definition.getInstructions());
                return AgentResponse.forConversation(request.getConversationId()).complete("offline response");
            }).when(runtimes).run(any(),any(),any(),any());
            assertThat(send(base,rev,Map.of("writer","second","tone","正式"),false,200)).contains("offline response");
            assertThat(send(base,rev,Map.of(),true,200)).contains("offline response").doesNotContain(a,b);
            assertThat(send(base,rev,Map.of("writer",a),true,400)).contains("invalid_parameter");
            assertThat(send(base,"stale",Map.of(),true,409)).contains("config_changed");
            assertThat(selected).containsExactly("agent-b/请使用正式风格","agent-a/请使用简短风格");
        }
    }

    @Test
    void publishedChoicesReachOnlyBoundNodesAndStaleOrForgedChoicesNeverRun() throws Exception {
        var calls = new CopyOnWriteArrayList<String>();
        var videos = new CopyOnWriteArrayList<Map<String,Object>>();
        http = http.mutate().responseTimeout(Duration.ofSeconds(30)).build();
        when(factory.getOrCreate(any())).thenAnswer(call -> {
            ModelEndpoint endpoint = call.getArgument(0);
            var chat = mock(ChatModel.class);
            when(chat.stream(any(),any(),any())).thenAnswer(turn -> {
                calls.add(endpoint.getModelName());
                return Flux.just(ChatResponse.builder().content(List.of(new TextBlock("offline response"))).build());
            });
            return ModelInstance.forChat(endpoint.getId(), endpoint, chat);
        });
        when(gateway.execute(any())).thenAnswer(call -> {
            videos.add(call.<ConnectorExecutionRequest>getArgument(0).arguments());
            return ConnectorResult.success(Map.of("status", "READY"));
        });
        try (var ignored = UserContextHolder.openScope(CurrentUser.builder().tenantId("default").userId("demo-user").build())) {
            for (var provider : List.of("qwen", "vllm")) {
                catalog.seedProvider(provider);
                credentials.upsertPrimary("default", provider, Map.of("apiKey","offline-only","baseUrl","http://127.0.0.1:1/v1"));
            }
            settings.setEnabled("default","vllm","wan2.2-ti2v-5b",ModelType.VIDEO,true);
            settings.setEnabled("default","qwen","wan2.6-t2v",ModelType.VIDEO,true);
            String a = register("writer-a"), b = register("writer-b"), fixed = register("fixed");
            String id = apps.create(SaveAppRequest.builder().tenantId("default").name("参数验收")
                    .appCode("invocation-test").mode("chatflow").build()).getId();
            var graph = JsonUtils.mapper().readTree(GRAPH.formatted(a,b,fixed));
            workflows.save(id,"default","参数验收","chatflow",graph);
            var v1 = workflows.publishDraft(id,"v1","test");
            apps.bindPublishedWorkflow(id,v1.getId());
            String debug = "/agent-start/console/apps/"+id+"/debug";
            String byId = "/agent-start/internal/apps/"+id;
            var published = config(APP);
            String rev = published.path("revision").asText();
            assertThat(rev).isNotBlank().isEqualTo(config(byId).path("revision").asText());
            assertThat(published.path("fields")).hasSize(3);
            assertThat(published.toString()).doesNotContain(a,b,"modelPolicies","providerName","credential","offline-only");
            assertThat(models.listByType("default", ModelType.VIDEO)).isEmpty();
            var imageEntry = config(APP, "image-to-video");
            assertThat(imageEntry.toString()).contains("标准").doesNotContain("高清");
            assertThat(send(APP, imageEntry.path("revision").asText(), Map.of(), true, 400, "image-to-video"))
                    .contains("invalid_parameter","首帧");
            assertThat(send(APP,rev,Map.of(),true,409,"image-to-video")).contains("config_changed");
            assertThat(calls).isEmpty();
            assertThat(videos).isEmpty();
            send(APP,rev,Map.of("duration",8,"writer","b","videoModel","quality"),false,200);
            assertThat(calls).containsExactly("fixed","writer-b");
            assertThat(videos).hasSize(1);
            assertThat(videos.getFirst().get("model")).isEqualTo(Map.of("providerName","qwen","modelName","wan2.6-t2v"));
            assertThat(videos.getFirst().get("parameters")).isEqualTo(Map.of("duration",8));
            String response = send(byId,rev,Map.of(),true,200);
            assertThat(response).contains("workflow_finished").doesNotContain(a,"wan2.2-ti2v-5b","offline-only");
            assertThat(calls).containsExactly("fixed","writer-b","fixed","writer-a");
            assertThat(videos.getLast().get("parameters")).isEqualTo(Map.of("duration",5));
            assertThat(videos.getLast().get("model")).isEqualTo(Map.of("providerName","vllm","modelName","wan2.2-ti2v-5b"));
            assertThat(send(APP,rev,Map.of("writer",b),true,400)).contains("invalid_parameter");
            assertThat(send(APP,rev,Map.of("duration","8"),false,400)).contains("invalid_parameter");

            var changed = JsonUtils.mapper().readTree(GRAPH.formatted(a,b,fixed).replace("视频模型","生成模型"));
            workflows.save(id,"default","参数验收","chatflow",changed);
            assertThat(config(debug).toString()).contains("生成模型");
            assertThat(config(APP)).isEqualTo(published);
            var v2 = workflows.publishDraft(id,"v2","test");
            apps.bindPublishedWorkflow(id,v2.getId());
            assertThat(send(APP,rev,Map.of(),true,409)).contains("config_changed");
            String newRev = config(APP).path("revision").asText();
            models.setEnabled("default",b,false);
            assertThat(config(APP).toString()).doesNotContain("第二写作模型");
            assertThat(send(APP,newRev,Map.of("writer","b"),true,409)).contains("config_changed");
            assertThat(send(APP,config(APP).path("revision").asText(),Map.of("writer","b"),false,409)).contains("model_unavailable");
            assertThat(videos).hasSize(2);
            assertThat(calls).hasSize(4);
            models.setEnabled("default",b,true);
            apps.bindPublishedWorkflow(id,v1.getId());
            assertThat(config(APP)).isEqualTo(published);
        }
    }

    private String register(String name) {
        return models.register(ModelRegistration.builder().tenantId("default").providerName("vllm")
                .modelName(name).modelType(ModelType.LLM).credentials(Map.of("apiKey","offline-only")).build()).getId();
    }

    private JsonNode config(String base) throws Exception {
        return config(base,"text-to-video");
    }

    private JsonNode config(String base, String entry) throws Exception {
        var bytes = http.get().uri(base+"/invocation-config?entry="+entry).exchange()
                .expectStatus().isOk().expectBody().returnResult().getResponseBody();
        return JsonUtils.mapper().readTree(bytes).path("data");
    }

    private String send(String base, String revision, Map<String,Object> params, boolean stream, int status) {
        return send(base, revision, params, stream, status, "text-to-video");
    }

    private String send(String base, String revision, Map<String,Object> params, boolean stream, int status, String entry) {
        var bytes = http.post().uri(base+"/chat/completions")
                .bodyValue(Map.of("stream",stream, "model","spring-agent",
                        "messages", List.of(Map.of("role","user","content","拍海浪")),
                        "data",Map.of("businessId","studio-video","entry",entry,"version",1,
                                "configRevision", revision,"parameters",params)))
                .exchange().expectStatus().isEqualTo(status).expectBody().returnResult().getResponseBody();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static final String GRAPH = """
        {"nodes":[
          {"id":"begin","type":"START","data":{"variables":[
            {"id":"w","name":"writer","label":"文案模型","type":"string","modelType":"LLM","defaultValue":"a","ui":{"exposed":true,"control":"model"}},
            {"id":"v","name":"videoModel","label":"视频模型","type":"string","modelType":"VIDEO","defaultValue":"standard","ui":{"exposed":true,"control":"model"}},
            {"name":"duration","label":"时长","type":"number","defaultValue":5,"options":[{"label":"5 秒","value":5},{"label":"8 秒","value":8}],"ui":{"exposed":true,"control":"select"}}],
            "invocation":{"version":1,"modelPolicies":{
              "w":[{"key":"a","label":"第一写作模型","ref":{"modelId":"%s"}},{"key":"b","label":"第二写作模型","ref":{"modelId":"%s"}}],
              "v":[{"key":"standard","label":"标准","ref":{"providerName":"vllm","modelName":"wan2.2-ti2v-5b"}},
                   {"key":"quality","label":"高清","ref":{"providerName":"qwen","modelName":"wan2.6-t2v"}}]}}}},
          {"id":"intent","type":"LLM","data":{"model":{"modelId":"%s"},"userPrompt":"{{#begin.query#}}"}},
          {"id":"write","type":"LLM","data":{"modelSelector":["begin","writer"],"userPrompt":"{{#begin.query#}}"}},
          {"id":"render","type":"CONNECTOR","data":{"provider":"plugin","connectorId":"media.video","actionId":"generate",
            "modelSelector":["begin","videoModel"],"inputs":{"prompt":"{{#begin.query#}}","parameters":{"duration":"{{#begin.duration#}}"}}}},
          {"id":"finish","type":"END","data":{"outputs":{"answer":"ok"}}}],
          "edges":[{"source":"begin","target":"intent"},{"source":"intent","target":"write"},
                   {"source":"write","target":"render"},{"source":"render","target":"finish"}]}
        """;
}
