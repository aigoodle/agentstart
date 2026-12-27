package io.aigoodle.knowledge.async;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.chunk.Chunk;
import io.aigoodle.knowledge.chunk.ChunkerRegistry;
import io.aigoodle.knowledge.chunk.StructuredDocumentChunker;
import io.aigoodle.knowledge.chunk.TextCleaner;
import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.KnowledgeDocumentEntity;
import io.aigoodle.knowledge.enums.DocumentStatus;
import io.aigoodle.knowledge.index.IndexingService;
import io.aigoodle.knowledge.mapper.DocumentIngestQueueMapper;
import io.aigoodle.knowledge.mapper.KnowledgeDocumentMapper;
import io.aigoodle.knowledge.reader.DocumentOcr;
import io.aigoodle.knowledge.reader.DocumentOcrProcessor;
import io.aigoodle.knowledge.reader.model.DocumentBlock;
import io.aigoodle.knowledge.reader.model.ParsedDocument;
import io.aigoodle.knowledge.service.DatasetCountChange;
import io.aigoodle.knowledge.service.DatasetService;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The actual "extract → clean → chunk → index" work — the same pipeline
 * {@code KnowledgeService.ingest()} runs, but split out so it can be executed
 * either inline (sync fallback) or off a queue consumer (async).
 *
 * <p>Loads context from the DB (dataset + processRule + the sidecar
 * {@link DocumentIngestQueueEntity}), runs the pipeline, updates document
 * status as it progresses, then deletes the sidecar row on success. A crash
 * mid-way leaves the sidecar row in place so a re-run picks up cleanly.</p>
 */
public class DocumentIngestionRunner {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionRunner.class);

    private final DatasetService datasetService;
    private final KnowledgeDocumentMapper documentMapper;
    private final DocumentIngestQueueMapper queueMapper;
    private final ChunkerRegistry chunkerRegistry;
    private final IndexingService indexingService;
    private final StructuredDocumentChunker structuredChunker;
    private final IngestionJobCoordinator coordinator;
    private DocumentOcr ocr;

    public DocumentIngestionRunner(
            DatasetService datasetService,
            KnowledgeDocumentMapper documentMapper,
            DocumentIngestQueueMapper queueMapper,
            ChunkerRegistry chunkerRegistry,
            IndexingService indexingService) {
        this(
                datasetService,
                documentMapper,
                queueMapper,
                chunkerRegistry,
                indexingService,
                new IngestionJobCoordinator(queueMapper, Duration.ofMinutes(5), Duration.ofSeconds(2), 5));
    }

    public DocumentIngestionRunner(
            DatasetService datasetService,
            KnowledgeDocumentMapper documentMapper,
            DocumentIngestQueueMapper queueMapper,
            ChunkerRegistry chunkerRegistry,
            IndexingService indexingService,
            IngestionJobCoordinator coordinator) {
        this.datasetService = datasetService;
        this.documentMapper = documentMapper;
        this.queueMapper = queueMapper;
        this.chunkerRegistry = chunkerRegistry;
        this.indexingService = indexingService;
        this.structuredChunker = new StructuredDocumentChunker(chunkerRegistry);
        this.coordinator = coordinator;
    }

    public void setDocumentOcr(DocumentOcr ocr) {
        this.ocr = ocr;
    }

    /**
     * Load the sidecar row + document + dataset, run the chunk/index pipeline,
     * update the document row's status as we go. Deletes the sidecar row on
     * success; leaves it in place on failure so the caller (queue impl) can
     * decide to retry or DLQ.
     *
     * @return {@code true} if the document reached {@code COMPLETED};
     *         {@code false} on failure. Never throws — the queue layer needs
     *         a clean boolean to make its retry/DLQ decision.
     */
    public boolean run(String tenantId, String documentId) {
        // Per-delivery identity also fences stale threads in the same worker pool.
        String workerId = UUID.randomUUID().toString();
        if (!coordinator.claim(tenantId, documentId, workerId)) {
            log.debug("Ingest task {} is missing, leased, delayed, or isolated", documentId);
            return true;
        }
        // A prior worker may have saved OCR pages immediately before this claim.
        DocumentIngestQueueEntity task = coordinator.find(tenantId, documentId);
        if (task == null || !workerId.equals(task.getClaimedBy())) return true;
        KnowledgeDocumentEntity doc = documentMapper.selectOne(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getTenantId, tenantId)
                .eq(KnowledgeDocumentEntity::getId, documentId)
                .last("LIMIT 1"));
        if (doc == null) {
            log.warn("Document {} referenced by ingest task no longer exists; dropping task", documentId);
            deleteTask(task);
            return true;
        }
        DatasetEntity dataset;
        try {
            dataset = datasetService.require(task.getTenantId(), doc.getDatasetId());
        } catch (Exception e) {
            log.error("Dataset {} for document {} not found; marking FAILED", doc.getDatasetId(), documentId);
            coordinator.withLease(task, () -> {
                markFailed(doc, "dataset not found: " + e.getMessage());
                deleteTask(task);
            });
            return false;
        }

        boolean recognizing = false;
        try {
            ProcessRule rule = datasetService.documentRule(dataset, doc);
            ParsedDocument parsed = task.getParsedDocumentJson() == null
                    ? null
                    : JsonUtils.parse(task.getParsedDocumentJson(), ParsedDocument.class);
            doc.setErrorMessage("");
            if (parsed != null && rule.isOcrEnabled()) {
                recognizing = true;
                if (parsed.getBlocks().stream().anyMatch(DocumentBlock::needsOcr)) {
                    if (!setStatus(task, doc, DocumentStatus.PARSING)) return true;
                    recognize(task, doc, parsed);
                }
                if (parsed.text().isBlank()) {
                    throw new IllegalArgumentException("未提取到可索引的文字，请检查 OCR 结果。");
                }
                recognizing = false;
            }
            if (!setStatus(task, doc, DocumentStatus.CHUNKING)) return true;

            Map<String, Object> baseMetadata = new HashMap<>();
            baseMetadata.put("documentName", doc.getName());
            baseMetadata.put("source", task.getSourceType());
            List<Chunk> chunks = parsed == null
                    ? chunkerRegistry
                            .get(rule.getTemplate())
                            .chunk(TextCleaner.clean(task.getRawText(), rule), rule, baseMetadata)
                    : structuredChunker.chunk(parsed, rule, baseMetadata);

            if (!setStatus(task, doc, DocumentStatus.INDEXING)) return true;

            int count = indexingService.index(dataset, doc, chunks);

            if (!coordinator.withLease(task, () -> {
                doc.setSegmentCount(count);
                doc.setStatus(DocumentStatus.COMPLETED);
                updateOwned(doc);
                datasetService.applyCountChange(dataset, DatasetCountChange.documentAdded(count));
                deleteTask(task);
            })) return true;
            log.info(
                    "Async-ingested document '{}' into dataset {} as {} segments",
                    doc.getName(),
                    doc.getDatasetId(),
                    count);
            return true;
        } catch (Exception e) {
            // No automatic retries for an OCR request whose billing outcome may be unknown.
            boolean isolate = recognizing;
            if (!coordinator.withLease(task, () -> {
                markFailed(doc, e.getMessage());
                coordinator.recordFailure(task, e.getMessage(), isolate);
            })) return true;
            log.error(
                    "Failed to async-ingest document '{}' into dataset {}: {}",
                    doc.getName(),
                    doc.getDatasetId(),
                    e.getMessage(),
                    e);
            return false;
        }
    }

    private void recognize(DocumentIngestQueueEntity task, KnowledgeDocumentEntity doc, ParsedDocument parsed) {
        String source = documentMapper.selectSourceDataBase64(task.getTenantId(), task.getDocumentId());
        if (source == null || source.isBlank()) {
            throw new IllegalStateException("未找到 OCR 所需的原始文件。");
        }
        DocumentOcr guarded = ocr == null
                ? null
                : (tenant, user, execution, image, mimeType) -> {
                    // Rendering a PDF page may have taken longer than our lease.
                    if (!coordinator.renew(task)) throw new IllegalStateException("OCR 任务租约已失效。");
                    return ocr.recognize(tenant, user, execution, image, mimeType);
                };
        DocumentOcrProcessor.enrich(
                guarded,
                task.getTenantId(),
                task.getUserId(),
                parsed,
                Base64.getDecoder().decode(source),
                progress -> savePage(task, doc, progress));
    }

    private void savePage(DocumentIngestQueueEntity task, KnowledgeDocumentEntity doc, ParsedDocument progress) {
        String text = progress.text();
        String json = JsonUtils.toJson(progress);
        String warnings = JsonUtils.toJson(progress.getWarnings());
        boolean saved = coordinator.checkpoint(task, json, text, () -> {
            int updated = documentMapper.update(
                    null,
                    ownedDocument(doc)
                            .set(KnowledgeDocumentEntity::getParsedDocumentJson, json)
                            .set(KnowledgeDocumentEntity::getWordCount, text.length())
                            .set(KnowledgeDocumentEntity::getParseWarningsJson, warnings));
            if (updated != 1) throw new IllegalStateException("OCR 文档已不存在。");
        });
        if (!saved) throw new IllegalStateException("OCR 任务租约已失效。");
        // Status updates must retain the last committed diagnostics, even if a later page fails.
        doc.setWordCount(text.length());
        doc.setParseWarningsJson(warnings);
    }

    private boolean setStatus(DocumentIngestQueueEntity task, KnowledgeDocumentEntity doc, DocumentStatus status) {
        return coordinator.withLease(task, () -> {
            doc.setStatus(status);
            updateOwned(doc);
        });
    }

    private void markFailed(KnowledgeDocumentEntity doc, String msg) {
        doc.setStatus(DocumentStatus.FAILED);
        doc.setErrorMessage(msg);
        updateOwned(doc);
    }

    private void updateOwned(KnowledgeDocumentEntity document) {
        documentMapper.update(document, ownedDocument(document));
    }

    private static LambdaUpdateWrapper<KnowledgeDocumentEntity> ownedDocument(KnowledgeDocumentEntity document) {
        return new LambdaUpdateWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getTenantId, document.getTenantId())
                .eq(KnowledgeDocumentEntity::getId, document.getId());
    }

    private void deleteTask(DocumentIngestQueueEntity task) {
        queueMapper.delete(new LambdaQueryWrapper<DocumentIngestQueueEntity>()
                .eq(DocumentIngestQueueEntity::getTenantId, task.getTenantId())
                .eq(DocumentIngestQueueEntity::getDocumentId, task.getDocumentId())
                .eq(DocumentIngestQueueEntity::getClaimedBy, task.getClaimedBy()));
    }
}
