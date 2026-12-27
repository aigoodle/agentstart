package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRagConfig;
import io.aigoodle.agent.knowledge.AgentKnowledgeSearchTool;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.config.RetrievalConfig;
import io.aigoodle.knowledge.entity.SegmentEntity;
import io.aigoodle.knowledge.enums.ChunkingTemplate;
import io.aigoodle.knowledge.mapper.SegmentMapper;
import io.aigoodle.knowledge.retrieve.RetrievalRequest;
import io.aigoodle.knowledge.service.CreateDatasetRequest;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.knowledge.service.UpdateDatasetRequest;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelRegistration;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.rag.api.RagPolicy;
import io.aigoodle.rag.api.RagRequest;
import io.aigoodle.rag.spi.RagPipeline;
import io.aigoodle.workflow.WorkflowTestApplication;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = WorkflowTestApplication.class, properties = "spring-agent.knowledge.vector-store=jdbc")
class RetrievalParityTest {
    private static final String TENANT = "retrieval-parity";
    private static final String TEXT = "alpha a\nalpha b\nalpha c";

    @Autowired
    private KnowledgeService knowledge;

    @Autowired
    private DatasetService datasets;

    @Autowired
    private RagPipeline pipeline;

    @Autowired
    private ModelService models;

    @Autowired
    private SegmentMapper segments;

    @Test
    void contextExpansionExcludesRebuildingAndNonmatchingNeighbors() {
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId(TENANT).userId("test").build(), () -> {
                    String id = createDocument();
                    var first = knowledge.retrieve(TENANT, id, "alpha").getFirst();
                    var staged = new SegmentEntity();
                    staged.setTenantId(TENANT);
                    staged.setDatasetId(id);
                    staged.setDocumentId(first.getDocumentId());
                    staged.setPosition(first.getPosition());
                    staged.setContent("staged text");
                    staged.setIndexVersionId("staging");
                    staged.setEnabled(true);
                    segments.insert(staged);
                    var saved = policy(true, 1, Map.of());
                    save(
                            id,
                            new RagPolicy(
                                    saved.queryPlanning(),
                                    saved.retrieval(),
                                    saved.fusion(),
                                    saved.rerank(),
                                    new RagPolicy.Context(true, 2, true, false, null, 6000),
                                    saved.budget()));
                    assertThat(knowledge
                                    .retrieve(TENANT, id, "alpha")
                                    .getFirst()
                                    .contextText())
                            .contains("alpha b")
                            .doesNotContain("staged text");
                    var filtered = knowledge.retrieve(
                            TENANT,
                            id,
                            RetrievalRequest.builder()
                                    .query("alpha")
                                    .metadataFilter(Map.of("position", first.getPosition()))
                                    .build());
                    assertThat(filtered).hasSize(1);
                    assertThat(filtered.getFirst().contextText()).isEqualTo("alpha a");
                    assertThat(filtered.getFirst().getMetadata()).doesNotContainKey("parentContent");
                });
    }

    @Test
    void sameThreeLineDocumentUsesTheSameVisibleContextInAllEntrypoints() {
        UserContextHolder.runAs(
                CurrentUser.builder().tenantId(TENANT).userId("test").build(), () -> {
                    String id = createDocument();
                    var policy = policy(false, 1, Map.of());
                    var request = new RagRequest(TENANT, List.of(id), "alpha", null, policy, null);
                    var evidence = pipeline.retrieve(request).evidence();
                    assertThat(evidence).hasSize(1);
                    var first = evidence.getFirst();
                    assertThat(first.context()).isEqualTo("alpha a");
                    assertThat(first.metadata()).doesNotContainKey("parentContent");
                    var legacy = knowledge.retrieve(TENANT, id, "alpha");
                    assertThat(legacy).hasSize(1);
                    assertThat(legacy.getFirst().contextText()).isEqualTo(first.context());
                    assertThat(legacy.getFirst().getParentContent()).isNull();

                    var output = workflow(id, Map.of());
                    assertThat(output.get("result")).isEqualTo(first.context());
                    assertThat(output.get("result[]")).isEqualTo(output.get("segments"));
                    assertThat(output.get("evidence")).isEqualTo(output.get("segments"));
                    assertThat(((Map<?, ?>) ((List<?>) output.get("evidence")).getFirst()).get("segmentId"))
                            .isEqualTo(first.segmentId());
                    var items = agent(List.of(id));
                    assertThat(items).hasSize(1);
                    assertThat(((Map<?, ?>) items.getFirst()).get("content")).isEqualTo(first.context());

                    save(id, policy(true, 0, Map.of()));
                    var expanded = workflow(id, Map.of());
                    assertThat(expanded.get("result")).isEqualTo(TEXT);
                    var parents = agent(List.of(id));
                    assertThat(parents).hasSize(1);
                    assertThat(((Map<?, ?>) parents.getFirst()).get("content")).isEqualTo(TEXT);
                    assertThat((List<?>) ((Map<?, ?>) parents.getFirst()).get("matchedSegmentIds"))
                            .hasSize(3);
                    // Agents, read-only evaluation and direct pipeline requests never write hit-test history.
                    knowledge.retrieveReadOnly(
                            TENANT,
                            List.of(id),
                            RetrievalRequest.builder().query("alpha").build());
                    assertThat(knowledge.listHitTestingHistory(TENANT, id, 20)).hasSize(3);

                    var missing = Map.<String, Object>of("source", "not-present");
                    assertThat(pipeline.retrieve(new RagRequest(
                                            TENANT, List.of(id), "alpha", null, policy(false, 0, missing), null))
                                    .evidence())
                            .isEmpty();
                    assertThat(pipeline.retrieve(new RagRequest(
                                            TENANT, List.of(id), "alpha", null, policy(false, 0, Map.of()), missing))
                                    .evidence())
                            .isEmpty();
                    assertThat(workflow(
                                            id,
                                            Map.of(
                                                    "metadataFilter",
                                                    "condition",
                                                    "metadataConditions",
                                                    List.of(Map.of(
                                                            "name",
                                                            "source",
                                                            "operator",
                                                            "IS",
                                                            "value",
                                                            "not-present"))))
                                    .get("result"))
                            .isEqualTo("");
                    save(id, policy(true, 0, missing));
                    assertThat(agent(List.of(id))).isEmpty();
                    assertThat(knowledge.retrieve(TENANT, id, "alpha")).isEmpty();
                    assertThat(pipeline.retrieve(new RagRequest(
                                            TENANT, List.of(id), "alpha", null, RagPolicy.defaults(), null))
                                    .evidence())
                            .isEmpty();
                    assertThatThrownBy(() -> pipeline.retrieve(new RagRequest(
                                    TENANT,
                                    List.of(id),
                                    "alpha",
                                    null,
                                    RagPolicy.defaults(),
                                    Map.of("source", "text"))))
                            .isInstanceOf(IllegalArgumentException.class)
                            .hasMessageContaining("source");
                    var other = createDocument();
                    var visible = agent(List.of(id, other));
                    assertThat(visible).hasSize(1);
                    assertThat(((Map<?, ?>) visible.getFirst()).get("datasetId"))
                            .isEqualTo(other);
                });
    }

    private String createDocument() {
        var model = models.register(ModelRegistration.builder()
                .tenantId(TENANT)
                .providerName("fake")
                .modelName("hash-embed")
                .modelType(ModelType.TEXT_EMBEDDING)
                .credentials(Map.of("dimensions", 256))
                .build());
        var rule = new ProcessRule();
        rule.setTemplate(ChunkingTemplate.PARENT_CHILD);
        rule.setParentMode(ProcessRule.ParentMode.FULL_DOC);
        rule.setChunkTokens(2);
        rule.setOverlapTokens(0);
        rule.setSeparators(List.of("\n"));
        var config = RetrievalConfig.vector();
        config.setRagPolicy(policy(false, 1, Map.of()));
        var dataset = datasets.create(CreateDatasetRequest.builder()
                .tenantId(TENANT)
                .name("three lines")
                .embeddingModelId(model.getId())
                .processRule(rule)
                .retrievalConfig(config)
                .build());
        var document = knowledge.addText(TENANT, dataset.getId(), "alpha.txt", TEXT);
        assertThat(document.getSegmentCount()).isEqualTo(3);
        return dataset.getId();
    }

    private static RagPolicy policy(boolean parent, int maxPerDoc, Map<String, Object> filter) {
        var defaults = RagPolicy.defaults();
        return new RagPolicy(
                defaults.queryPlanning(),
                new RagPolicy.Retrieval(List.of(RagPolicy.Channel.VECTOR), 30, 1, filter, 0d, maxPerDoc),
                defaults.fusion(),
                new RagPolicy.Rerank(
                        false, "score", null, 30, 3, defaults.rerank().timeout(), true),
                new RagPolicy.Context(parent, 0, true, false, null, 6000),
                defaults.budget());
    }

    private void save(String id, RagPolicy policy) {
        var config = RetrievalConfig.vector();
        config.setRagPolicy(policy);
        var patch = new UpdateDatasetRequest();
        patch.setRetrievalConfig(config);
        datasets.update(TENANT, id, patch);
    }

    private List<?> agent(List<String> ids) {
        var tool = new AgentKnowledgeSearchTool(
                pipeline,
                AgentDefinition.builder()
                        .tenantId(TENANT)
                        .datasetIds(ids)
                        .ragConfig(new AgentRagConfig(null, 6, 3, 3))
                        .build());
        var result = (Map<?, ?>) tool.execute(Map.of("queries", List.of("alpha")));
        assertThat((List<?>) result.get("failures")).isEmpty();
        return (List<?>) result.get("evidence");
    }

    private Map<String, Object> workflow(String id, Map<String, Object> filter) {
        var context = ExecutionContext.start(Map.of("query", "alpha"), null, null);
        context.setTenantId(TENANT);
        var node = NodeDef.of("kb", NodeType.KNOWLEDGE_RETRIEVAL)
                .with("datasetIds", List.of(id))
                .with("topK", 3)
                .with("dataset", filter);
        return new KnowledgeRetrievalNodeExecutor(knowledge)
                .execute(node, context)
                .getOutputs();
    }
}
