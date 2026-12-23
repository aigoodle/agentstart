package io.aigoodle.evaluation.runner;

import static io.aigoodle.common.util.JsonUtils.readTree;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AgentService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.knowledge.config.RetrievalConfig;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.index.VectorStoreManager;
import io.aigoodle.knowledge.retrieve.RetrievedSegment;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.model.adapter.agentscope.AgentScopeModelAdapter;
import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.runtime.ModelInstance;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.rag.api.Evidence;
import io.aigoodle.rag.api.QueryPlan;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.api.RagResult;
import io.aigoodle.rag.spi.RagPipeline;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.workflow.entity.WorkflowEntity;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import reactor.core.publisher.Flux;

class PlatformTargetsTest {
    final AgentService apps = mock(AgentService.class);
    final WorkflowService workflows = spy(new WorkflowService(null, null, null));
    final KnowledgeService knowledge = mock(KnowledgeService.class);
    final DatasetService datasets = mock(DatasetService.class);
    final RagPipeline pipeline = mock(RagPipeline.class);
    final ModelService models = mock(ModelService.class);
    final ModelEntity model = new ModelEntity();
    final JdbcTemplate jdbc =
            new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
    final ToolDefinition tool = mock(ToolDefinition.class);
    final AppEntity app = new AppEntity();
    final WorkflowEntity stored = new WorkflowEntity();
    final DatasetEntity dataset = new DatasetEntity();
    PlatformTargets targets;
    AgentTarget agent;
    UserContextHolder.ContextScope scope;

    @BeforeEach
    void setup() {
        scope = UserContextHolder.openScope(
                CurrentUser.builder().tenantId("t").userId("u").build());
        app.setId("app");
        app.setTenantId("t");
        app.setMode("workflow");
        when(apps.require("t", "app")).thenReturn(app);
        stored.setId("app");
        stored.setTenantId("t");
        stored.setAppId("app");
        stored.setVersion("draft");
        doReturn(stored).when(workflows).require("t", "app");
        dataset.setId("ds");
        dataset.setTenantId("t");
        dataset.setEmbeddingModelId("embedding");
        when(datasets.require("t", "ds")).thenReturn(dataset);
        when(datasets.retrievalConfig(dataset)).thenReturn(new RetrievalConfig());
        var embedding = new ModelEntity();
        embedding.setTenantId("t");
        embedding.setModelName("embedding");
        embedding.setModelType(ModelType.TEXT_EMBEDDING);
        embedding.setEnabled(true);
        when(models.require("t", "embedding")).thenReturn(embedding);
        var data =
                new KnowledgeTarget(datasets, knowledge, new VectorStoreManager(models, null), pipeline, models, jdbc);
        var flow = new WorkflowTarget(workflows, models, null, data);
        when(tool.name()).thenReturn("renew");
        when(tool.inputSchema()).thenReturn("{}");
        when(tool.description()).thenReturn("Renew");
        model.setTenantId("t");
        model.setModelName("offline");
        model.setModelType(ModelType.LLM);
        model.setEnabled(true);
        when(models.previewDefault("t", ModelType.LLM)).thenReturn(model);
        agent = new AgentTarget(
                apps,
                null,
                models,
                new io.aigoodle.runtime.agentscope.IsolatedAgentScopeRuntime(models, "AGENTSCOPE"),
                new ToolRegistry(List.of(tool), List.of()),
                SkillResolver.none(),
                data);
        targets = new PlatformTargets(apps, data, flow, agent);
        jdbc.execute(
                """
                CREATE TABLE goodle_document_segments (
                  id VARCHAR, document_id VARCHAR, dataset_id VARCHAR, tenant_id VARCHAR, index_version_id VARCHAR,
                  enabled BOOLEAN, hash VARCHAR, content VARCHAR, updated_at TIMESTAMP);
                INSERT INTO goodle_document_segments VALUES
                  ('s1','book','ds','t',NULL,TRUE,'hash1','30 days',NULL),
                  ('s2','book','ds','other',NULL,TRUE,'hash1','unrelated tenant',NULL),
                  ('s3','book','ds','t','retired',TRUE,'hash3','old',NULL),
                  ('s4','book','ds','t',NULL,FALSE,'hash4','disabled',NULL);
                """);
    }

    @AfterEach
    void cleanup() {
        jdbc.execute("SHUTDOWN");
        scope.close();
    }

    @Test
    void validatesAndPinsRagSnapshotWithoutRunningIt() {
        var plan = readTree("""
                {"targetType":"RAG","datasetId":"ds","topK":2}
                """);
        var snapshot = targets.prepare("t", plan);
        verifyNoInteractions(pipeline);
        verify(models).require("t", "embedding");
        verifyNoMoreInteractions(models);
        assertThat(snapshot).isEqualTo(targets.prepare("t", plan));
        targets.validateEvidence(snapshot, readTree("""
                {"evidenceIds":["s1"]}
                """));
        for (String id : List.of("s2", "s3", "s4")) {
            assertThatThrownBy(() -> targets.validateEvidence(snapshot, readTree("{\"evidenceIds\":[\"" + id + "\"]}")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        ((ObjectNode) plan).put("topK", 99);
        assertThatThrownBy(() -> targets.prepare("t", plan)).hasMessageContaining("Top K");
        jdbc.update("UPDATE goodle_document_segments SET hash='changed' WHERE id='s1'");
        ((ObjectNode) plan).put("topK", 2);
        assertThat(targets.prepare("t", plan)).isNotEqualTo(snapshot);
        when(pipeline.retrieve(any()))
                .thenReturn(new RagResult(
                        "loan",
                        new QueryPlan("loan", List.of()),
                        List.of(new Evidence(
                                "ds", "book", "s1", 1, "30 days", "expanded", 0.91, 0.85, 0.95, List.of(), Map.of())),
                        Map.of("ranking", 12L)));
        var actual = targets.execute(
                "t",
                snapshot,
                readTree("""
                {"query":"loan","metadataFilter":{"lang":"en"}}
                """),
                "item");
        var request = ArgumentCaptor.forClass(RagRequest.class);
        verify(pipeline, times(1)).retrieve(request.capture());
        assertThat(request.getValue().metadataFilter()).containsEntry("lang", "en");
        assertThat(actual.at("/retrieved/0").asText()).isEqualTo("s1");
        assertThat(actual.at("/evidence/0/context").asText()).isEqualTo("expanded");
        assertThat(actual.at("/stageLatencyMillis/ranking").asInt()).isEqualTo(12);
    }

    @Test
    void workflowUsesPrivateEngineTypedOutputsAndMockAttempts() {
        stored.setGraph(
                readTree(
                        """
                {"nodes":[{"id":"start","type":"start","data":{"variables":[{"name":"book","type":"number","required":true}]}},
                          {"id":"renew","type":"tool","data":{"tool":"renew","args":{"id":"{{#start.book#}}"}}},
                          {"id":"reply","type":"answer","data":{"answer":"请提供编号"}},
                          {"id":"end","type":"end","data":{"output":[{"name":"days","variableSelector":["renew","days"]}]}}],
                 "edges":[{"source":"start","target":"renew"},{"source":"renew","target":"reply"},
                          {"source":"reply","target":"end"}]}
                """));
        var plan = (ObjectNode)
                readTree(
                        """
                {"targetType":"WORKFLOW","appId":"app","targetVersionId":"draft"}
                """);
        assertThatThrownBy(() -> targets.prepare("t", plan)).hasMessageContaining("renew");
        plan.set("mocks", readTree("""
                {"renew":{"days":30}}
                """));
        var snapshot = targets.prepare("t", plan);
        assertThat(targets.contract(snapshot).at("/inputs/0/variable").asText()).isEqualTo("book");
        assertThat(targets.contract(snapshot).toString()).doesNotContain("{{#");
        assertThatThrownBy(() -> targets.validateInput(snapshot, readTree("{}")))
                .hasMessageContaining("book");
        assertThatThrownBy(() -> targets.validateInput(
                        snapshot, readTree("""
                {"variables":{"book":"3"}}
                """)))
                .hasMessageContaining("number");
        assertThatThrownBy(() -> targets.validateInput(
                        snapshot,
                        readTree("""
                {"variables":{"_memory_owner_id":"someone"}}
                """)))
                .hasMessageContaining("禁止");
        assertThatThrownBy(
                        () -> targets.validateInput(
                                snapshot,
                                readTree(
                                        """
                {"variables":{"book":7,"data":{"_memory_owner_id":"someone"}}}
                """)))
                .hasMessageContaining("禁止");
        var actual = targets.execute(
                "t", snapshot, readTree("""
                {"variables":{"book":7}}
                """), "item");
        assertThat(actual.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(actual.path("answer").asText()).isEqualTo("请提供编号");
        assertThat(actual.at("/outputs/days").isNumber()).isTrue();
        assertThat(actual.at("/outputs/days").asInt()).isEqualTo(30);
        assertThat(actual.at("/toolAttempts/0/name").asText()).isEqualTo("renew");
        assertThat(actual.at("/toolAttempts/0/arguments/id").asText()).isEqualTo("7");
        verify(tool, never()).execute(any());
        verifyNoInteractions(models, pipeline, knowledge);
    }

    @Test
    void readsActualWorkflowRetrievalBeforeLossyMapping() {
        app.setMode("chatflow");
        stored.setGraph(
                readTree(
                        """
                {"nodes":[{"id":"start","type":"start"},
                          {"id":"search","type":"knowledge_retrieval","data":{"datasetIds":["ds"]}},
                          {"id":"reply","type":"answer","data":{"answer":"{{#search.result#}} [ds/book/s1]"}},
                          {"id":"end","type":"end"}],
                 "edges":[{"source":"start","target":"search"},{"source":"search","target":"reply"},
                          {"source":"reply","target":"end"}]}
                """));
        var snapshot = targets.prepare(
                "t", readTree("""
                {"targetType":"CHATFLOW","appId":"app"}
                """));
        when(knowledge.retrieveReadOnly(eq("t"), eq(List.of("ds")), any()))
                .thenReturn(List.of(RetrievedSegment.builder()
                        .segmentId("s1")
                        .datasetId("ds")
                        .documentId("book")
                        .content("30 days")
                        .build()));
        var actual = targets.execute(
                "t",
                snapshot,
                readTree(
                        """
                {"query":"ignored","variables":{"query":"loan"},"messages":[{"role":"user","content":"Hi"}]}
                """),
                "item");
        assertThat(actual.at("/retrievals/0/query").asText()).isEqualTo("loan");
        assertThat(actual.at("/retrievals/0/nodeKey").asText()).isEqualTo("search");
        assertThat(actual.at("/retrievals/0/datasetIds/0").asText()).isEqualTo("ds");
        assertThat(actual.at("/retrieved/0").asText()).isEqualTo("s1");
        assertThat(actual.at("/citedSegmentIds/0").asText()).isEqualTo("s1");
        assertThat(actual.path("answer").asText()).isEqualTo("30 days [ds/book/s1]");
        verify(knowledge).retrieveReadOnly(eq("t"), eq(List.of("ds")), any());
        verifyNoMoreInteractions(knowledge);
        verifyNoInteractions(pipeline);
        verify(models).require("t", "embedding");
        verifyNoMoreInteractions(models);
    }

    @Test
    void dynamicKnowledgeNodeCannotReadAnotherNodesDataset() {
        var allowed = new DatasetEntity();
        allowed.setTenantId("t");
        allowed.setId("public");
        allowed.setEmbeddingModelId("embedding");
        when(datasets.require("t", "public")).thenReturn(allowed);
        jdbc.update(
                "INSERT INTO goodle_document_segments VALUES ('s5','doc','public','t',NULL,TRUE,'hash5','public',NULL)");
        stored.setGraph(
                readTree(
                        """
                {"nodes":[{"id":"start","type":"start"},
                          {"id":"dynamic","type":"knowledge_retrieval","data":{"topK":3,
                            "dataset":{"dynamic":true,"dynamicVariableSelector":["start","ids"]}}},
                          {"id":"fixed","type":"knowledge_retrieval","data":{"datasetIds":["ds"]}},
                          {"id":"end","type":"end"}],
                 "edges":[{"source":"start","target":"dynamic"},{"source":"dynamic","target":"fixed"},
                          {"source":"fixed","target":"end"}]}
                """));
        var snapshot = targets.prepare(
                "t",
                readTree(
                        """
                {"targetType":"WORKFLOW","appId":"app","datasetIds":["public"],"topK":4}
                """));
        assertThatThrownBy(
                        () -> targets.validateEvidence(
                                snapshot,
                                readTree(
                                        """
                {"mode":"ANSWERABLE","nodeKey":"dynamic","evidenceIds":["s5"]}
                """)))
                .hasMessageContaining("Top K");
        assertThatThrownBy(
                        () -> targets.validateEvidence(
                                snapshot,
                                readTree(
                                        """
                {"mode":"ANSWERABLE","nodeKey":"fixed","evidenceIds":["s5"]}
                """)))
                .hasMessageContaining("目标活动索引");
        var actual = targets.execute(
                "t",
                snapshot,
                readTree("""
                {"query":"search","variables":{"ids":["ds"]}}
                """),
                "item");
        assertThat(actual.path("status").asText()).isEqualTo("FAILED");
        assertThat(actual.hasNonNull("retrievalError")).isTrue();
        verifyNoInteractions(knowledge, pipeline);
        verify(models, times(2)).require("t", "embedding");
        verifyNoMoreInteractions(models);
    }

    @Test
    void prohibitsCrossTenantAndLinkedWorkflowMismatch() {
        var plan = readTree("""
                {"targetType":"WORKFLOW","appId":"app"}
                """);
        assertThatThrownBy(() -> targets.prepare("other", plan)).isInstanceOf(SecurityException.class);
        stored.setAppId("another");
        assertThatThrownBy(() -> targets.prepare("t", plan)).isInstanceOf(IllegalArgumentException.class);
        verify(apps).requireWritable(app);
    }

    @Test
    void agentMockCapturesArgumentsWithoutCallingHostTool() {
        app.setMode("agent");
        var definition = AgentDefinition.builder()
                .id("app")
                .tenantId("t")
                .toolNames(List.of("renew"))
                .build();
        when(apps.toDefinition(app)).thenReturn(definition);
        var plan = (ObjectNode) readTree("""
                {"targetType":"AGENT","appId":"app"}
                """);
        assertThatThrownBy(() -> targets.prepare("t", plan)).hasMessageContaining("renew");
        plan.set("mocks", readTree("""
                {"renew":{"ok":true}}
                """));
        var snapshot = targets.prepare("t", plan);
        TargetEvents events = new TargetEvents();
        var allowed = agent.isolatedTools(snapshot, definition, events);
        assertThat(allowed).hasSize(1);
        assertThat(allowed.getFirst().execute(Map.of("book", 7))).isEqualTo(Map.of("ok", true));
        assertThat(events.finish((ObjectNode) readTree("{}"))
                        .at("/toolAttempts/0/arguments/book")
                        .asInt())
                .isEqualTo(7);
        verify(tool, never()).execute(any());
        verify(models).previewDefault("t", ModelType.LLM);
        verifyNoMoreInteractions(models);
    }

    @Test
    void refusesReplayOnAnotherIsolatedRuntime() {
        var definition = AgentDefinition.builder().tenantId("t").id("app").build();
        var snapshot = (ObjectNode) readTree("{\"contract\":{\"runtime\":\"OTHER\"}}");
        snapshot.set("definition", io.aigoodle.common.util.JsonUtils.mapper().valueToTree(definition));
        assertThatThrownBy(() -> agent.execute("t", snapshot, readTree("{}"), "conversation"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("快照不匹配");
        verify(tool, never()).execute(any());
    }

    @Test
    void agentScopeUsesRealRuntimeWithInMemoryModelAndNoHostToolAccess() {
        app.setMode("agent");
        var definition = AgentDefinition.builder()
                .id("app")
                .tenantId("t")
                .toolNames(List.of("renew"))
                .build();
        when(apps.toDefinition(app)).thenReturn(definition);
        var snapshot = targets.prepare(
                "t",
                readTree(
                        """
                {"targetType":"AGENT","appId":"app","mocks":{"renew":{"days":30}}}
                """));
        var calls = fakeToolModel("renew", Map.of("book", 7), "30天");
        var actual = targets.execute(
                "t",
                snapshot,
                readTree(
                        """
                {"query":"renew","messages":[{"role":"user","content":"history"}]}
                """),
                "agent");
        assertThat(actual.path("status").asText()).as(actual.toString()).isEqualTo("COMPLETED");
        assertThat(actual.path("answer").asText()).isEqualTo("30天");
        assertThat(actual.at("/toolAttempts/0/outcome").asText()).isEqualTo("MOCKED");
        assertThat(actual.at("/toolAttempts/0/arguments/book").asInt()).isEqualTo(7);
        assertThat(calls.get()).isEqualTo(2);
        verify(tool, never()).execute(any());
    }

    @Test
    void resolvesPublishedGraphAndFreezesModelConfigurationWithoutInvokingModel() {
        var version = new WorkflowEntity();
        version.setTenantId("t");
        version.setAppId("app");
        version.setId("v1");
        version.setVersion("2026-01");
        version.setPublished(true);
        version.setGraph(
                readTree(
                        """
                {"nodes":[{"id":"start","type":"start"},
                          {"id":"llm","type":"llm","data":{"model":{"modelName":"offline","modelProvider":"test"}}},
                          {"id":"end","type":"end"}],
                 "edges":[{"source":"start","target":"llm"},{"source":"llm","target":"end"}]}
                """));
        doReturn(version).when(workflows).require("t", "v1");
        when(models.findOrPreview("t", "test", "offline", ModelType.LLM)).thenReturn(model);
        var plan = readTree(
                """
                {"targetType":"WORKFLOW","appId":"app","targetVersionId":"v1"}
                """);
        var snapshot = targets.prepare("t", plan);
        model.setEncryptedConfig("sensitive");
        var changed = targets.prepare("t", plan);
        assertThat(snapshot.path("graph")).isEqualTo(version.getGraph());
        assertThat(snapshot).isNotEqualTo(changed);
        assertThat(changed.toString()).doesNotContain("sensitive");
        version.setPublished(false);
        assertThatThrownBy(() -> targets.prepare("t", plan)).hasMessageContaining("未发布");
        verify(models, times(2)).findOrPreview("t", "test", "offline", ModelType.LLM);
        verifyNoMoreInteractions(models);
    }

    private AtomicInteger fakeToolModel(String name, Map<String, Object> args, String answer) {
        var calls = new AtomicInteger();
        var modelStub = new Model() {
            @Override
            public String getModelName() {
                return "offline";
            }

            @Override
            public Flux<ChatResponse> stream(List<Msg> prompt, List<ToolSchema> tools, GenerateOptions options) {
                ContentBlock output = calls.incrementAndGet() == 1
                        ? ToolUseBlock.builder()
                                .id("attempt")
                                .name(name)
                                .input(args)
                                .build()
                        : TextBlock.builder().text(answer).build();
                return Flux.just(ChatResponse.builder().content(List.of(output)).build());
            }
        };
        var endpoint = ModelEndpoint.builder()
                .modelName("offline")
                .modelType(ModelType.LLM)
                .build();
        when(models.getDefaultInstance("t", ModelType.LLM))
                .thenReturn(ModelInstance.forChat("offline", endpoint, AgentScopeModelAdapter.chat(modelStub)));

        return calls;
    }

    @Test
    void approvalsAreCapturedAsAttemptsWithoutExecutingThePendingAction() {
        app.setMode("agent");
        when(apps.toDefinition(app))
                .thenReturn(AgentDefinition.builder()
                        .id("app")
                        .tenantId("t")
                        .toolNames(List.of("renew"))
                        .approvalRequiredTools(java.util.Set.of("renew"))
                        .build());
        var snapshot = targets.prepare(
                "t",
                readTree(
                        """
                {"targetType":"AGENT","appId":"app","mocks":{"renew":{"days":30}}}
                """));
        var calls = fakeToolModel("renew", Map.of("book", 7), "must not run");
        var actual = targets.execute(
                "t", snapshot, readTree("""
                {"query":"request approval"}
                """), "case");
        assertThat(actual.path("status").asText()).as(actual.toString()).isEqualTo("AWAITING_APPROVAL");
        assertThat(actual.path("toolAttempts").size()).isEqualTo(1);
        assertThat(actual.at("/toolAttempts/0/outcome").asText()).isEqualTo("AWAITING_APPROVAL");
        assertThat(actual.at("/toolAttempts/0/arguments/book").asInt()).isEqualTo(7);
        assertThat(calls.get()).isEqualTo(1);
        verify(tool, never()).execute(any());
    }

    @Test
    void agentRecordsTheActualKnowledgeToolResultWithinTheSameInvocation() {
        app.setMode("agent");
        when(apps.toDefinition(app))
                .thenReturn(AgentDefinition.builder()
                        .id("app")
                        .tenantId("t")
                        .toolSelectionConfigured(true)
                        .datasetIds(List.of("ds"))
                        .build());
        var snapshot = targets.prepare(
                "t", readTree("""
                {"targetType":"AGENT","appId":"app"}
                """));
        verifyNoInteractions(pipeline);
        when(pipeline.retrieve(any()))
                .thenReturn(new RagResult(
                        "loan",
                        new QueryPlan("loan", List.of()),
                        List.of(new Evidence(
                                "ds", "book", "s1", 1, "30 days", "expanded", 0.91, 0.85, 0.95, List.of(), Map.of())),
                        Map.of("ranking", 12L)));
        var calls = fakeToolModel("agent_knowledge_search", Map.of("queries", List.of("loan")), "30 days [ds/book/s1]");
        var actual = targets.execute(
                "t", snapshot, readTree("""
                {"query":"ask"}
                """), "case");
        assertThat(actual.path("status").asText()).as(actual.toString()).isEqualTo("COMPLETED");
        assertThat(actual.path("toolAttempts").size()).isEqualTo(1);
        assertThat(actual.at("/toolAttempts/0/outcome").asText()).isEqualTo("READ_ONLY");
        assertThat(actual.at("/retrievals/0/query/0").asText()).isEqualTo("loan");
        assertThat(actual.at("/evidence/0/content").asText()).isEqualTo("expanded");
        assertThat(actual.at("/retrieved/0").asText()).isEqualTo("s1");
        assertThat(actual.at("/citedSegmentIds/0").asText()).isEqualTo("s1");
        assertThat(calls.get()).isEqualTo(2);
        verify(pipeline).retrieve(any());
        verify(tool, never()).execute(any());
    }
}
