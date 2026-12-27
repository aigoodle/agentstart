package io.aigoodle.knowledge.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.KnowledgeTestApplication;
import io.aigoodle.knowledge.async.DocumentIngestQueueEntity;
import io.aigoodle.knowledge.async.DocumentIngestionRunner;
import io.aigoodle.knowledge.async.IngestionJobCoordinator;
import io.aigoodle.knowledge.async.IngestionRecoveryService;
import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.KnowledgeDocumentEntity;
import io.aigoodle.knowledge.entity.SegmentEntity;
import io.aigoodle.knowledge.enums.ChunkingTemplate;
import io.aigoodle.knowledge.enums.DocumentStatus;
import io.aigoodle.knowledge.enums.IndexingTechnique;
import io.aigoodle.knowledge.enums.IngestionJobStatus;
import io.aigoodle.knowledge.mapper.DocumentIngestQueueMapper;
import io.aigoodle.knowledge.mapper.KnowledgeDocumentMapper;
import io.aigoodle.knowledge.reader.DocumentOcr;
import io.aigoodle.knowledge.reader.model.DocumentBlock;
import io.aigoodle.knowledge.reader.model.ParsedDocument;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelRegistration;
import io.aigoodle.model.service.ModelService;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Proves the async ingest path (sync fallback flavour — no broker needed for
 * the test) reaches {@code COMPLETED} without blocking the caller, that the
 * sidecar {@code document_ingest_queue} row is cleaned up on success, and
 * that segments end up in the vector store just like the sync path.
 *
 * <p>Run flavour: SpringBootTest with
 * {@code spring-agent.knowledge.async.enabled=true} — the auto-config sees no
 * RabbitTemplate on the classpath (starter-amqp is optional; we don't pull
 * it into the test), so it wires the in-memory {@code SyncDocumentIngestionQueue}
 * pool. That still exercises the whole async surface end-to-end.</p>
 */
@SpringBootTest(classes = KnowledgeTestApplication.class)
@TestPropertySource(
        properties = {
            "spring-agent.knowledge.async.enabled=true",
            "spring-agent.knowledge.async.worker-threads=2",
            "spring-agent.knowledge.vector-store=jdbc",
        })
class AsyncIngestionTest {

    @Autowired
    private ModelService modelService;

    @Autowired
    private DatasetService datasetService;

    @Autowired
    private KnowledgeService knowledgeService;

    @Autowired
    private KnowledgeDocumentMapper documentMapper;

    @Autowired
    private DocumentIngestQueueMapper queueMapper;

    @Autowired
    private DocumentIngestionRunner runner;

    @Autowired
    private IngestionJobCoordinator coordinator;

    @Autowired
    private IngestionRecoveryService recovery;

    @MockitoBean
    private DocumentOcr ocr;

    private DatasetEntity dataset(String tenant) {
        var m = modelService.register(ModelRegistration.builder()
                .tenantId(tenant)
                .providerName("fake")
                .modelName("hash-embed")
                .modelType(ModelType.TEXT_EMBEDDING)
                .credentials(Map.of("dimensions", 256))
                .build());
        return datasetService.create(CreateDatasetRequest.builder()
                .tenantId(tenant)
                .name("async-ds")
                .embeddingModelId(m.getId())
                .indexingTechnique(IndexingTechnique.HIGH_QUALITY)
                .build());
    }

    private KnowledgeDocumentEntity reload(KnowledgeDocumentEntity doc) {
        return documentMapper.selectOne(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getTenantId, doc.getTenantId())
                .eq(KnowledgeDocumentEntity::getId, doc.getId()));
    }

    private KnowledgeDocumentEntity awaitCompleted(KnowledgeDocumentEntity doc) {
        // The worker may finish before we first read the sidecar. Wait for the document and its own cleanup.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(reload(doc).getStatus()).isEqualTo(DocumentStatus.COMPLETED);
            assertThat(coordinator.find(doc.getTenantId(), doc.getId())).isNull();
        });
        return reload(doc);
    }

    @Test
    void addTextAsyncCompletesAndCleansUpSidecar() {
        DatasetEntity ds = dataset("async-test");

        // addText now enqueues + returns immediately when async is on.
        KnowledgeDocumentEntity doc = knowledgeService.addText(
                ds.getTenantId(),
                ds.getId(),
                "sample.txt",
                "Alpha beta gamma. Delta epsilon zeta. Eta theta iota kappa. "
                        + "Repeat: alpha beta gamma delta epsilon zeta eta theta.");
        assertNotNull(doc.getId());
        assertEquals(
                DocumentStatus.PENDING, doc.getStatus(), "Async submission must return with the doc in PENDING state");

        KnowledgeDocumentEntity duplicate = knowledgeService.addText(
                ds.getTenantId(),
                ds.getId(),
                "copy.txt",
                "Alpha beta gamma. Delta epsilon zeta. Eta theta iota kappa. "
                        + "Repeat: alpha beta gamma delta epsilon zeta eta theta.");
        assertEquals(doc.getId(), duplicate.getId(), "Identical async submissions must be idempotent");

        var reloaded = awaitCompleted(doc);
        assertTrue(
                reloaded.getSegmentCount() != null && reloaded.getSegmentCount() > 0,
                "Document must land with a segment count");
        verifyNoInteractions(ocr);
    }

    @Test
    void onlyScannedPagesRunOnWorkerAndReplayResumesAtTheUnfinishedPage() throws Exception {
        String tenant = "async-mixed";
        var ds = dataset(tenant);
        var worker = new AtomicReference<Thread>();
        when(ocr.recognize(eq(tenant), eq("submitter"), anyString(), any(byte[].class), eq("image/png")))
                .thenAnswer(call -> {
                    worker.set(Thread.currentThread());
                    return "Second page";
                })
                .thenThrow(new IllegalStateException("Third page unavailable"))
                .thenReturn("Third page");
        var rule = ProcessRule.naive();
        rule.setOcrEnabled(true);
        rule.setTemplate(ChunkingTemplate.STRUCTURE_AWARE);
        byte[] source = mixedPdf();
        KnowledgeDocumentEntity doc;
        UserContextHolder.set(
                CurrentUser.builder().tenantId(tenant).userId("submitter").build());
        try {
            doc = knowledgeService.addFile(tenant, ds.getId(), "mixed.pdf", source, rule);
        } finally {
            UserContextHolder.clear();
        }
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PENDING);
        await().atMost(Duration.ofSeconds(10)).until(() -> reload(doc).getStatus() == DocumentStatus.FAILED);
        assertThat(worker.get()).isNotNull().isNotSameAs(Thread.currentThread());
        var task = coordinator.find(tenant, doc.getId());
        assertThat(task.getStatus()).isEqualTo(IngestionJobStatus.POISONED);
        assertThat(task.getRetryCount()).isOne();
        assertThat(task.getLastError()).isEqualTo("Third page unavailable");
        assertThat(task.getRawText()).isEqualTo("Native first page\n\nSecond page");
        assertThat(task.getParsedDocumentJson())
                .isEqualTo(documentMapper.selectParsedDocumentJson(tenant, doc.getId()));
        var partial = JsonUtils.parse(task.getParsedDocumentJson(), ParsedDocument.class);
        assertThat(partial.getBlocks())
                .filteredOn(DocumentBlock::needsOcr)
                .extracting(DocumentBlock::getPage)
                .containsExactly(3);
        assertThat(partial.getWarnings()).hasSize(1);
        assertThat(reload(doc).getParseWarningsJson()).isEqualTo(JsonUtils.toJson(partial.getWarnings()));
        assertThat(reload(doc).getWordCount()).isEqualTo(partial.text().length());

        var duplicate = knowledgeService.addFile(tenant, ds.getId(), "failed-copy.pdf", source, rule);
        assertThat(duplicate.getId()).isEqualTo(doc.getId());
        assertThat(duplicate.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(runner.run(tenant, doc.getId())).isTrue();
        verify(ocr, times(2)).recognize(any(), any(), any(), any(), any());
        assertThat(recovery.replay("other-tenant", doc.getId())).isFalse();
        assertThat(recovery.replay(tenant, doc.getId())).isTrue();
        var completed = awaitCompleted(doc);
        var parsed =
                JsonUtils.parse(documentMapper.selectParsedDocumentJson(tenant, doc.getId()), ParsedDocument.class);
        assertThat(parsed.text()).isEqualTo("Native first page\n\nSecond page\n\nThird page");
        assertThat(completed.getWordCount()).isEqualTo(parsed.text().length());
        assertThat(completed.getParseWarningsJson()).isEqualTo("[]");
        assertThat(completed.getSegmentCount()).isEqualTo(3);
        assertThat(knowledgeService.listSegments(tenant, ds.getId(), doc.getId(), 1, 5))
                .extracting(SegmentEntity::getContent)
                .containsExactly("Native first page", "Second page", "Third page");
        assertThat(completed.getErrorMessage()).isEmpty();
        assertThat(knowledgeService
                        .addFile(tenant, ds.getId(), "copy.pdf", source, rule)
                        .getId())
                .isEqualTo(doc.getId());
        verify(ocr, times(3)).recognize(any(), any(), any(), any(), any());
    }

    @Test
    void mixedPdfWithOcrDisabledIndexesOnlyItsNativeText() throws Exception {
        var ds = dataset("async-no-ocr");
        var doc = knowledgeService.addFile(ds.getTenantId(), ds.getId(), "mixed.pdf", mixedPdf(), ProcessRule.naive());
        assertThat(awaitCompleted(doc).getWordCount()).isEqualTo("Native first page".length());
        verifyNoInteractions(ocr);
    }

    @Test
    void imageWithoutNativeTextIsRecognizedBeforeChunking() {
        var ds = dataset("async-image");
        var rule = ProcessRule.naive();
        rule.setOcrEnabled(true);
        byte[] source = image();
        when(ocr.recognize(eq(ds.getTenantId()), any(), anyString(), eq(source), eq("image/png")))
                .thenReturn("Picture");
        var doc = knowledgeService.addFile(ds.getTenantId(), ds.getId(), "scan.png", source, rule);
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PENDING);
        assertThat(awaitCompleted(doc).getWordCount()).isEqualTo("Picture".length());
        verify(ocr).recognize(any(), any(), any(), any(), any());
    }

    @Test
    void emptyRecognitionIsIsolatedAndReplayDoesNotBillForTheCompletedPage() {
        var ds = dataset("async-empty");
        var rule = ProcessRule.naive();
        rule.setOcrEnabled(true);
        when(ocr.recognize(any(), any(), any(), any(), any())).thenReturn("   ");
        var doc = knowledgeService.addFile(ds.getTenantId(), ds.getId(), "empty.png", image(), rule);
        await().atMost(Duration.ofSeconds(10)).until(() -> reload(doc).getStatus() == DocumentStatus.FAILED);
        var task = coordinator.find(ds.getTenantId(), doc.getId());
        assertThat(task.getStatus()).isEqualTo(IngestionJobStatus.POISONED);
        var parsed = JsonUtils.parse(task.getParsedDocumentJson(), ParsedDocument.class);
        assertThat(parsed.getWarnings()).hasSize(1);
        assertThat(parsed.getBlocks()).noneMatch(DocumentBlock::needsOcr);
        assertThat(coordinator.replay(ds.getTenantId(), doc.getId())).isTrue();
        assertThat(runner.run(ds.getTenantId(), doc.getId())).isFalse();
        assertThat(coordinator.find(ds.getTenantId(), doc.getId()).getStatus()).isEqualTo(IngestionJobStatus.POISONED);
        verify(ocr).recognize(any(), any(), any(), any(), any());
    }

    @Test
    void staleWorkersCannotCommitCheckpointsAndFailedDocumentWritesRollBackTheQueue() {
        var task = new DocumentIngestQueueEntity();
        task.setTenantId("lease-test");
        task.setDocumentId("lease-document");
        task.setDatasetId("lease-dataset");
        task.setStatus(IngestionJobStatus.READY);
        task.setRawText("original");
        queueMapper.insert(task);
        String tenant = task.getTenantId();
        String document = task.getDocumentId();
        assertThat(coordinator.claim(tenant, document, "first")).isTrue();
        var first = coordinator.find(tenant, document);
        assertThat(coordinator.claim(tenant, document, "second")).isFalse();
        queueMapper.update(
                null,
                new LambdaUpdateWrapper<DocumentIngestQueueEntity>()
                        .eq(DocumentIngestQueueEntity::getTenantId, tenant)
                        .eq(DocumentIngestQueueEntity::getDocumentId, document)
                        .set(
                                DocumentIngestQueueEntity::getLeaseExpiresAt,
                                LocalDateTime.now().minusMinutes(1)));
        assertThat(coordinator.renew(first)).isFalse();
        assertThat(coordinator.claim(tenant, document, "second")).isTrue();
        assertThat(coordinator.checkpoint(first, "stale", "stale", () -> {
                    throw new AssertionError("lease lost");
                }))
                .isFalse();
        var second = coordinator.find(tenant, document);
        assertThatThrownBy(() -> coordinator.checkpoint(second, "new", "new", () -> {
                    throw new IllegalStateException("write failed");
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(coordinator.find(tenant, document).getRawText()).isEqualTo("original");
        assertThat(coordinator.renew(second)).isTrue();
        assertThat(coordinator.find(tenant, document).getLeaseExpiresAt()).isAfterOrEqualTo(second.getLeaseExpiresAt());
    }

    private static byte[] image() {
        return java.util.Base64.getDecoder()
                .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aJpAAAAAASUVORK5CYII=");
    }

    private static byte[] mixedPdf() throws Exception {
        try (var pdf = new PDDocument();
                var out = new ByteArrayOutputStream()) {
            var first = new PDPage(new PDRectangle(200, 200));
            pdf.addPage(first);
            pdf.addPage(new PDPage(new PDRectangle(200, 200)));
            pdf.addPage(new PDPage(new PDRectangle(200, 200)));
            try (var stream = new PDPageContentStream(pdf, first)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(10, 100);
                stream.showText("Native first page");
                stream.endText();
            }
            pdf.save(out);
            return out.toByteArray();
        }
    }
}
