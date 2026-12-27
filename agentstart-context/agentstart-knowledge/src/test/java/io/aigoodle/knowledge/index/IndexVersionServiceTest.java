package io.aigoodle.knowledge.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.aigoodle.knowledge.KnowledgeTestApplication;
import io.aigoodle.knowledge.chunk.Chunk;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.enums.IndexVersionStatus;
import io.aigoodle.knowledge.enums.IndexingTechnique;
import io.aigoodle.knowledge.service.CreateDatasetRequest;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelRegistration;
import io.aigoodle.model.service.ModelService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = KnowledgeTestApplication.class, properties = "spring-agent.knowledge.vector-store=jdbc")
class IndexVersionServiceTest {
    @Autowired
    private DatasetService datasetService;

    @Autowired
    private IndexVersionService versionService;

    @Autowired
    private KnowledgeService knowledge;

    @Autowired
    private IndexingService indexing;

    @Autowired
    private ModelService models;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void atomicallyActivatesAndRollsBackGenerations() {
        var model = models.register(ModelRegistration.builder()
                .tenantId("index-version-test")
                .providerName("fake")
                .modelName("hash-embed")
                .modelType(ModelType.TEXT_EMBEDDING)
                .credentials(Map.of("dimensions", 256))
                .build());
        DatasetEntity dataset = datasetService.create(CreateDatasetRequest.builder()
                .tenantId("index-version-test")
                .name("versioned")
                .indexingTechnique(IndexingTechnique.HIGH_QUALITY)
                .embeddingModelId(model.getId())
                .build());
        String tenant = dataset.getTenantId();
        String id = dataset.getId();
        var doc = knowledge.addText(tenant, id, "doc", "alpha");
        var doc2 = knowledge.addText(tenant, id, "other", "beta");
        var v1 = versionService.beginRebuild(
                dataset.getTenantId(), dataset.getId(), "v1", "embed-v1", "chunk-v1", "aaa");
        var v2 = versionService.beginRebuild(
                dataset.getTenantId(), dataset.getId(), "v2", "embed-v2", "chunk-v2", "bbb");

        assertThatThrownBy(() -> versionService.activate(tenant, id, v1.getId()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> versionService.markReady(tenant, id, v1.getId()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(knowledge.retrieve(tenant, id, "alpha")).isNotEmpty();
        for (var version : List.of(v1, v2)) {
            indexing.index(dataset, doc, List.of(new Chunk("alpha", 0)), version.getId());
            assertThatThrownBy(() -> versionService.markReady(tenant, id, version.getId()))
                    .isInstanceOf(IllegalStateException.class);
            indexing.index(dataset, doc2, List.of(new Chunk("beta", 0)), version.getId());
            versionService.markReady(tenant, id, version.getId());
        }
        assertThat(knowledge.listSegments(tenant, id, doc.getId(), 1, 20)).hasSize(1);
        versionService.activate(tenant, id, v1.getId());
        var manual = knowledge.appendSegment(tenant, id, doc.getId(), "manual telescope");
        assertThat(manual.getIndexVersionId()).isEqualTo(v1.getId());
        assertThat(knowledge.retrieve(tenant, id, "telescope"))
                .anyMatch(hit -> hit.getSegmentId().equals(manual.getId()));
        assertThatThrownBy(() -> versionService.activate(tenant, id, v2.getId()))
                .isInstanceOf(IllegalStateException.class);
        knowledge.deleteSegment(tenant, id, doc.getId(), manual.getId());
        assertThat(knowledge.requireDocument(tenant, id, doc.getId()).getSegmentCount())
                .isOne();
        assertThat(datasetService.require(tenant, id).getSegmentCount()).isEqualTo(2);
        var old = knowledge.listSegments(tenant, id, doc.getId(), 1, 20).getFirst();
        versionService.activate(tenant, id, v2.getId());
        assertThatThrownBy(() -> knowledge.updateSegment(tenant, id, doc.getId(), old.getId(), "wrong version"))
                .isInstanceOf(RuntimeException.class);
        assertThat(knowledge.listSegments(tenant, id, doc.getId(), 1, 20))
                .singleElement()
                .satisfies(row -> assertThat(row.getIndexVersionId()).isEqualTo(v2.getId()));

        assertThat(versionService.list(dataset.getTenantId(), dataset.getId()))
                .filteredOn(v -> v.getId().equals(v1.getId()))
                .singleElement()
                .extracting(v -> v.getStatus())
                .isEqualTo(IndexVersionStatus.RETIRED);
        assertThat(versionService.list(dataset.getTenantId(), dataset.getId()))
                .filteredOn(v -> v.getId().equals(v2.getId()))
                .singleElement()
                .extracting(v -> v.getStatus())
                .isEqualTo(IndexVersionStatus.ACTIVE);

        versionService.activate(dataset.getTenantId(), dataset.getId(), v1.getId());
        assertThat(datasetService
                        .require(dataset.getTenantId(), dataset.getId())
                        .getActiveIndexVersionId())
                .isEqualTo(v1.getId());
        var stale = knowledge.listSegments(tenant, id, doc.getId(), 1, 10).getFirst();
        knowledge.updateSegment(tenant, id, doc.getId(), stale.getId(), "edited");
        assertThatThrownBy(() -> versionService.activate(tenant, id, v2.getId()))
                .isInstanceOf(IllegalStateException.class);
        knowledge.updateSegment(tenant, id, doc.getId(), stale.getId(), "alpha");
        jdbc.update(
                "DELETE FROM goodle_embeddings WHERE tenant_id = ? AND dataset_id = ? AND id IN "
                        + "(SELECT vector_id FROM goodle_document_segments WHERE tenant_id = ? AND index_version_id = ?)",
                tenant,
                id,
                tenant,
                v2.getId());
        assertThatThrownBy(() -> versionService.activate(tenant, id, v2.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("向量");
        assertThat(knowledge.retrieve(tenant, id, "alpha")).isNotEmpty();
    }
}
