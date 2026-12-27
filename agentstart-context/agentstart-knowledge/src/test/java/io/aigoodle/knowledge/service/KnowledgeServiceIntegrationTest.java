package io.aigoodle.knowledge.service;

import static org.junit.jupiter.api.Assertions.*;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.knowledge.KnowledgeTestApplication;
import io.aigoodle.knowledge.async.DocumentIngestQueueEntity;
import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.config.RetrievalConfig;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.HitTestingLogEntity;
import io.aigoodle.knowledge.entity.KnowledgeDocumentEntity;
import io.aigoodle.knowledge.entity.SegmentEntity;
import io.aigoodle.knowledge.enums.ChunkingTemplate;
import io.aigoodle.knowledge.enums.IndexingTechnique;
import io.aigoodle.knowledge.enums.RetrievalMethod;
import io.aigoodle.knowledge.mapper.DocumentIngestQueueMapper;
import io.aigoodle.knowledge.mapper.HitTestingLogMapper;
import io.aigoodle.knowledge.mapper.KnowledgeDocumentMapper;
import io.aigoodle.knowledge.mapper.SegmentMapper;
import io.aigoodle.knowledge.retrieve.RetrievalRequest;
import io.aigoodle.knowledge.retrieve.RetrievedSegment;
import io.aigoodle.model.entity.ModelEntity;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelRegistration;
import io.aigoodle.model.service.ModelService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = KnowledgeTestApplication.class)
class KnowledgeServiceIntegrationTest {
    @Autowired
    private org.apache.ibatis.session.SqlSessionFactory sqlSessionFactory;

    @Autowired
    private ModelService modelService;

    @Autowired
    private DatasetService datasetService;

    @Autowired
    private KnowledgeService knowledgeService;

    @Autowired
    private KnowledgeDocumentMapper documentMapper;

    @Autowired
    private SegmentMapper segmentMapper;

    @Autowired
    private DocumentIngestQueueMapper queueMapper;

    @Autowired
    private HitTestingLogMapper hitTestingLogMapper;

    private static final String DOC = String.join(
            "\n",
            "Cats are independent pets that enjoy sleeping all day.",
            "Dogs are loyal animals and love playing fetch outdoors.",
            "Paris is the capital city of France and very beautiful.",
            "Python is a popular programming language for data science.");

    private String registerEmbeddingModel() {
        ModelEntity m = modelService.register(ModelRegistration.builder()
                .tenantId("kb")
                .providerName("fake")
                .modelName("hash-embed")
                .modelType(ModelType.TEXT_EMBEDDING)
                .credentials(Map.of("dimensions", 256))
                .build());
        return m.getId();
    }

    private DatasetEntity highQualityDataset(ChunkingTemplate template) {
        ProcessRule rule = new ProcessRule();
        rule.setTemplate(template);
        rule.setChunkTokens(12);
        rule.setOverlapTokens(2);
        rule.setParentChunkTokens(40);
        return datasetService.create(CreateDatasetRequest.builder()
                .tenantId("kb")
                .name("kb-" + template)
                .embeddingModelId(registerEmbeddingModel())
                .indexingTechnique(IndexingTechnique.HIGH_QUALITY)
                .processRule(rule)
                .retrievalConfig(RetrievalConfig.vector())
                .build());
    }

    @Test
    void ingestAndHybridRetrieve() {
        DatasetEntity ds = highQualityDataset(ChunkingTemplate.NAIVE);
        var doc = knowledgeService.addText(ds.getTenantId(), ds.getId(), "animals.txt", DOC);
        assertEquals("COMPLETED", doc.getStatus().name());
        assertTrue(doc.getSegmentCount() > 0);

        List<RetrievedSegment> dogs = knowledgeService.retrieve(ds.getTenantId(), ds.getId(), "dogs loyal fetch");
        assertFalse(dogs.isEmpty(), "should retrieve something for 'dogs'");
        assertTrue(
                dogs.get(0).getContent().toLowerCase().contains("dog"),
                "top hit should be the dogs chunk, was: " + dogs.get(0).getContent());

        List<RetrievedSegment> py =
                knowledgeService.retrieve(ds.getTenantId(), ds.getId(), "python programming language");
        assertTrue(
                py.get(0).getContent().toLowerCase().contains("python"),
                "top hit should be the python chunk, was: " + py.get(0).getContent());

        // vector retrieval exposes the similarity score
        assertTrue(dogs.get(0).getScore() > 0);
        assertTrue(dogs.get(0).getVectorScore() > 0);
    }

    @Test
    void persistenceGuardRejectsCrossTenantDatasetAccess() {
        assertTrue(
                sqlSessionFactory.getConfiguration().getInterceptors().stream()
                        .anyMatch(interceptor ->
                                interceptor instanceof io.aigoodle.persistence.TenantSqlGuardInterceptor),
                () -> "Registered SQL interceptors: "
                        + sqlSessionFactory.getConfiguration().getInterceptors());
        UserContextHolder.set(
                CurrentUser.builder().userId("knowledge-test").tenantId("kb-a").build());
        try {
            DatasetEntity owned = datasetService.create(CreateDatasetRequest.builder()
                    .tenantId("kb-a")
                    .name("guarded-kb")
                    .indexingTechnique(IndexingTechnique.HIGH_QUALITY)
                    .embeddingModelId("test-embedding")
                    .build());
            assertTenantMismatch(() -> datasetService.require("kb-b", owned.getId()));
            assertTenantMismatch(() -> datasetService.create(CreateDatasetRequest.builder()
                    .tenantId("kb-b")
                    .name("forged-kb")
                    .indexingTechnique(IndexingTechnique.HIGH_QUALITY)
                    .embeddingModelId("test-embedding")
                    .build()));
            assertTenantMismatch(() -> documentMapper.selectList(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                    .eq(KnowledgeDocumentEntity::getTenantId, "kb-b")));
            assertTenantMismatch(() -> segmentMapper.selectList(
                    new LambdaQueryWrapper<SegmentEntity>().eq(SegmentEntity::getTenantId, "kb-b")));
            assertTenantMismatch(() -> queueMapper.selectList(new LambdaQueryWrapper<DocumentIngestQueueEntity>()
                    .eq(DocumentIngestQueueEntity::getTenantId, "kb-b")));
            assertTenantMismatch(() -> hitTestingLogMapper.selectList(
                    new LambdaQueryWrapper<HitTestingLogEntity>().eq(HitTestingLogEntity::getTenantId, "kb-b")));
            assertTenantMismatch(() -> documentMapper.selectById("unguarded-id"));
        } finally {
            UserContextHolder.clear();
        }
    }

    private static void assertTenantMismatch(org.junit.jupiter.api.function.Executable executable) {
        Throwable failure = assertThrows(RuntimeException.class, executable);
        Throwable root = failure;
        while (root.getCause() != null) root = root.getCause();
        assertInstanceOf(SecurityException.class, root);
    }

    @Test
    void vectorRetrievalWorks() {
        DatasetEntity ds = highQualityDataset(ChunkingTemplate.NAIVE);
        knowledgeService.addText(ds.getTenantId(), ds.getId(), "animals.txt", DOC);

        var vec = knowledgeService.retrieve(
                ds.getTenantId(),
                ds.getId(),
                RetrievalRequest.builder()
                        .query("capital of France Paris")
                        .method(RetrievalMethod.VECTOR)
                        .build());
        assertTrue(vec.get(0).getContent().toLowerCase().contains("paris"));
    }

    @Test
    void parentChildRetrievalReturnsParentContext() {
        DatasetEntity ds = highQualityDataset(ChunkingTemplate.PARENT_CHILD);
        knowledgeService.addText(ds.getTenantId(), ds.getId(), "animals.txt", DOC.repeat(2));

        var res = knowledgeService.retrieve(ds.getTenantId(), ds.getId(), "dogs loyal fetch");
        assertFalse(res.isEmpty());
        RetrievedSegment top = res.get(0);
        assertNotNull(top.getParentContent(), "parent-child chunks must carry parent context");
        assertTrue(top.contextText().length() >= top.getContent().length());
    }

    @Test
    void metadataFilterRestrictsResults() {
        DatasetEntity ds = highQualityDataset(ChunkingTemplate.NAIVE);
        knowledgeService.addText(ds.getTenantId(), ds.getId(), "animals.txt", DOC);
        knowledgeService.addText(
                ds.getTenantId(), ds.getId(), "other.txt", "Dogs also appear in this second document.");

        var filtered = knowledgeService.retrieve(
                ds.getTenantId(),
                ds.getId(),
                RetrievalRequest.builder()
                        .query("dogs")
                        .metadataFilter(Map.of("documentName", "other.txt"))
                        .build());
        assertFalse(filtered.isEmpty());
        assertTrue(filtered.stream()
                .allMatch(r -> "other.txt".equals(r.getMetadata().get("documentName"))));
    }

    @Test
    void deleteDocumentRemovesSegments() {
        DatasetEntity ds = highQualityDataset(ChunkingTemplate.NAIVE);
        var doc = knowledgeService.addText(ds.getTenantId(), ds.getId(), "animals.txt", DOC);
        assertFalse(knowledgeService
                .retrieve(ds.getTenantId(), ds.getId(), "python")
                .isEmpty());

        knowledgeService.deleteDocument(ds.getTenantId(), ds.getId(), doc.getId());
        assertTrue(
                knowledgeService
                        .retrieve(ds.getTenantId(), ds.getId(), "python")
                        .isEmpty(),
                "after deletion nothing should be retrievable");
    }

    @Test
    void documentEnabledFlagControlsAllRetrievalPaths() {
        DatasetEntity ds = highQualityDataset(ChunkingTemplate.NAIVE);
        var doc = knowledgeService.addText(ds.getTenantId(), ds.getId(), "toggle.txt", DOC);
        assertFalse(knowledgeService
                .retrieve(ds.getTenantId(), ds.getId(), "python")
                .isEmpty());

        var disabled = knowledgeService.setDocumentEnabled(ds.getTenantId(), ds.getId(), doc.getId(), false);
        assertFalse(disabled.getEnabled());
        assertTrue(knowledgeService
                .retrieve(ds.getTenantId(), ds.getId(), "python")
                .isEmpty());

        var enabled = knowledgeService.setDocumentEnabled(ds.getTenantId(), ds.getId(), doc.getId(), true);
        assertTrue(enabled.getEnabled());
        assertFalse(knowledgeService
                .retrieve(ds.getTenantId(), ds.getId(), "python")
                .isEmpty());
    }

    @Test
    void retrievalCanExpandAdjacentChunkContext() {
        DatasetEntity ds = highQualityDataset(ChunkingTemplate.NAIVE);
        RetrievalConfig config = RetrievalConfig.vector();
        config.setNeighborWindow(1);
        UpdateDatasetRequest patch = new UpdateDatasetRequest();
        patch.setRetrievalConfig(config);
        datasetService.update(ds.getTenantId(), ds.getId(), patch);
        knowledgeService.addText(ds.getTenantId(), ds.getId(), "animals.txt", DOC);

        RetrievedSegment hit = knowledgeService
                .retrieve(ds.getTenantId(), ds.getId(), "dogs loyal fetch")
                .get(0);
        assertNotNull(hit.getExpandedContext());
        assertTrue(hit.contextText().length() >= hit.getContent().length());
    }

    @Test
    void batchRuleMatchesPreviewWithoutOverwritingDefaultsAndSurvivesReparse() {
        var dataset = highQualityDataset(ChunkingTemplate.QA);
        var rule = new ProcessRule();
        rule.setTemplate(ChunkingTemplate.PARENT_CHILD);
        rule.setChunkTokens(512);
        rule.setOverlapTokens(0);
        byte[] bytes = "知".repeat(900).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var preview = knowledgeService.previewChunks(bytes, "sample.txt", rule, 10);
        assertEquals(
                List.of(512, 388),
                preview.chunks().stream().map(c -> c.tokens()).toList());
        var document = knowledgeService.addFile("kb", dataset.getId(), "sample.txt", bytes, rule);
        assertEquals(2, document.getSegmentCount());
        var stored = datasetService.require("kb", dataset.getId());
        assertEquals(ChunkingTemplate.QA, datasetService.processRule(stored).getTemplate());
        assertEquals(
                rule,
                datasetService.documentRule(
                        stored, knowledgeService.requireDocument("kb", stored.getId(), document.getId())));
        knowledgeService.reparseDocument("kb", stored.getId(), document.getId());
        var rows = knowledgeService.listSegments("kb", stored.getId(), document.getId(), 1, 20);
        assertEquals(
                preview.chunks().stream().map(c -> c.text()).toList(),
                rows.stream().map(SegmentEntity::getContent).toList());
        var wrongModel = new UpdateDatasetRequest();
        wrongModel.setEmbeddingModelId("does-not-exist");
        datasetService.update("kb", stored.getId(), wrongModel);
        assertThrows(
                RuntimeException.class, () -> knowledgeService.reparseDocument("kb", stored.getId(), document.getId()));
        var after = knowledgeService.listSegments("kb", stored.getId(), document.getId(), 1, 20);
        assertEquals(
                rows.stream().map(SegmentEntity::getId).toList(),
                after.stream().map(SegmentEntity::getId).toList());
        assertEquals(
                "COMPLETED",
                knowledgeService
                        .requireDocument("kb", stored.getId(), document.getId())
                        .getStatus()
                        .name());
    }

    @Test
    void parentDoesNotExposeEditedDisabledOrDeletedChildren() {
        var dataset = highQualityDataset(ChunkingTemplate.PARENT_CHILD);
        var rule = new ProcessRule();
        rule.setTemplate(ChunkingTemplate.PARENT_CHILD);
        rule.setChunkTokens(3);
        rule.setOverlapTokens(0);
        String id = dataset.getId();
        var doc = knowledgeService.addFile(
                "kb", id, "phrases.txt", "甲乙丙丁戊己庚辛壬".getBytes(java.nio.charset.StandardCharsets.UTF_8), rule);
        var rows = knowledgeService.listSegments("kb", id, doc.getId(), 1, 10);
        assertEquals(3, rows.size());
        String first = rows.getFirst().getId();
        String middle = rows.get(1).getId();
        knowledgeService.updateSegment("kb", id, doc.getId(), first, "改后");
        knowledgeService.setSegmentEnabled("kb", id, doc.getId(), middle, false);
        assertThrows(
                io.aigoodle.common.exception.PlatformException.class,
                () -> knowledgeService.reparseDocument("kb", id, doc.getId()));
        knowledgeService.setDocumentEnabled("kb", id, doc.getId(), false);
        knowledgeService.setDocumentEnabled("kb", id, doc.getId(), true);
        assertFalse(
                knowledgeService.requireSegment("kb", id, doc.getId(), middle).getEnabled());
        String metadata =
                knowledgeService.requireSegment("kb", id, doc.getId(), first).getMetadataJson();
        assertTrue(metadata.contains("改后") && !metadata.contains("甲乙丙") && !metadata.contains("丁戊己"));
        knowledgeService.deleteSegment("kb", id, doc.getId(), first);
        assertFalse(knowledgeService
                .requireSegment("kb", id, doc.getId(), rows.getLast().getId())
                .getMetadataJson()
                .contains("改后"));
        assertEquals(2, datasetService.require("kb", id).getSegmentCount());
        assertEquals(2, knowledgeService.requireDocument("kb", id, doc.getId()).getSegmentCount());
        var failed = knowledgeService.addFile("kb", id, "scan.png", new byte[] {1});
        assertEquals("FAILED", failed.getStatus().name());
        knowledgeService.deleteDocument("kb", id, failed.getId());
        assertEquals(1, datasetService.require("kb", id).getDocumentCount());
        knowledgeService.retrieve("kb", id, "庚辛壬");
        datasetService.delete("kb", id);
        assertTrue(segmentMapper
                .selectList(new LambdaQueryWrapper<SegmentEntity>()
                        .eq(SegmentEntity::getTenantId, "kb")
                        .eq(SegmentEntity::getDatasetId, id))
                .isEmpty());
        assertTrue(documentMapper
                .selectList(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                        .eq(KnowledgeDocumentEntity::getTenantId, "kb")
                        .eq(KnowledgeDocumentEntity::getDatasetId, id))
                .isEmpty());
        assertTrue(hitTestingLogMapper
                .selectList(new LambdaQueryWrapper<HitTestingLogEntity>()
                        .eq(HitTestingLogEntity::getTenantId, "kb")
                        .eq(HitTestingLogEntity::getDatasetId, id))
                .isEmpty());
    }

    @Test
    void failedMultiPageOcrRetainsCompletedPagesForInPlaceRetry() throws Exception {
        byte[] source;
        try (var pdf = new org.apache.pdfbox.pdmodel.PDDocument();
                var out = new java.io.ByteArrayOutputStream()) {
            pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            pdf.save(out);
            source = out.toByteArray();
        }
        var dataset = highQualityDataset(ChunkingTemplate.ONE);
        var rule = new ProcessRule();
        rule.setOcrEnabled(true);
        rule.setTemplate(ChunkingTemplate.ONE);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        knowledgeService.setDocumentOcr((tenant, user, execution, image, mime) -> switch (calls.incrementAndGet()) {
            case 1 -> "Page alpha";
            case 2 -> throw new IllegalStateException("Service unavailable");
            case 3 -> "Page beta";
            default -> throw new AssertionError("Completed pages must not be sent again");
        });
        try {
            var doc = knowledgeService.addFile("kb", dataset.getId(), "mixed.pdf", source, rule);
            assertEquals("FAILED", doc.getStatus().name());
            assertEquals(
                    "Page alpha",
                    knowledgeService
                            .getParsedDocument("kb", dataset.getId(), doc.getId())
                            .text());
            var retried = knowledgeService.reparseDocument("kb", dataset.getId(), doc.getId());
            assertEquals("COMPLETED", retried.getStatus().name());
            assertEquals(
                    "Page alpha\n\nPage beta",
                    knowledgeService
                            .getParsedDocument("kb", dataset.getId(), doc.getId())
                            .text());
            assertEquals(3, calls.get());
            assertEquals(1, datasetService.require("kb", dataset.getId()).getDocumentCount());
        } finally {
            knowledgeService.setDocumentOcr(null);
        }
    }
}
