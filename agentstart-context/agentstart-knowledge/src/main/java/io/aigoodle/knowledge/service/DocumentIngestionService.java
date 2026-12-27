package io.aigoodle.knowledge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.knowledge.async.DocumentIngestQueueEntity;
import io.aigoodle.knowledge.async.DocumentIngestionQueue;
import io.aigoodle.knowledge.async.DocumentIngestionTask;
import io.aigoodle.knowledge.chunk.Chunk;
import io.aigoodle.knowledge.chunk.ChunkerRegistry;
import io.aigoodle.knowledge.chunk.StructuredDocumentChunker;
import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.entity.DatasetEntity;
import io.aigoodle.knowledge.entity.KnowledgeDocumentEntity;
import io.aigoodle.knowledge.enums.DocumentStatus;
import io.aigoodle.knowledge.enums.IngestionJobStatus;
import io.aigoodle.knowledge.index.IndexingService;
import io.aigoodle.knowledge.mapper.DocumentIngestQueueMapper;
import io.aigoodle.knowledge.mapper.KnowledgeDocumentMapper;
import io.aigoodle.knowledge.reader.DocumentExtractor;
import io.aigoodle.knowledge.reader.DocumentOcr;
import io.aigoodle.knowledge.reader.DocumentOcrProcessor;
import io.aigoodle.knowledge.reader.model.BlockType;
import io.aigoodle.knowledge.reader.model.DocumentBlock;
import io.aigoodle.knowledge.reader.model.ParsedDocument;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Coordinates extraction, chunking, indexing and document status transitions. */
final class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);
    private static final int DEFAULT_PREVIEW_LIMIT = 10;
    private static final int MAX_PREVIEW_LIMIT = 50;

    private final DatasetService datasetService;
    private final KnowledgeDocumentMapper documentMapper;
    private DocumentOcr ocr;
    private final IndexingService indexingService;
    private final DocumentExtractor extractor;
    private final StructuredDocumentChunker structuredChunker;

    private DocumentIngestionQueue ingestionQueue;
    private DocumentIngestQueueMapper queueMapper;

    DocumentIngestionService(
            DatasetService datasetService,
            KnowledgeDocumentMapper documentMapper,
            ChunkerRegistry chunkerRegistry,
            IndexingService indexingService,
            DocumentExtractor extractor) {
        this.datasetService = datasetService;
        this.documentMapper = documentMapper;
        this.indexingService = indexingService;
        this.extractor = extractor;
        this.structuredChunker = new StructuredDocumentChunker(chunkerRegistry);
    }

    void setDocumentOcr(DocumentOcr ocr) {
        this.ocr = ocr;
    }

    void configureQueue(DocumentIngestionQueue ingestionQueue, DocumentIngestQueueMapper queueMapper) {
        this.ingestionQueue = ingestionQueue;
        this.queueMapper = queueMapper;
    }

    KnowledgeDocumentEntity addText(String datasetId, String name, String text) {
        return addText(UserContextHolder.currentTenantId(), datasetId, name, text);
    }

    KnowledgeDocumentEntity addText(String tenantId, String datasetId, String name, String text) {
        return submit(
                tenantId,
                datasetId,
                name,
                "text",
                plainDocument(name, "text", extractor.extractText(text)),
                null,
                null,
                true);
    }

    KnowledgeDocumentEntity addMarkdown(String datasetId, String name, String markdown) {
        return addMarkdown(UserContextHolder.currentTenantId(), datasetId, name, markdown);
    }

    KnowledgeDocumentEntity addMarkdown(String tenantId, String datasetId, String name, String markdown) {
        return submit(
                tenantId,
                datasetId,
                name,
                "markdown",
                extractor.parse(
                        "markdown", extractor.extractMarkdown(markdown, name).getBytes(StandardCharsets.UTF_8), name),
                null,
                null,
                true);
    }

    KnowledgeDocumentEntity addFile(String datasetId, String filename, byte[] bytes) {
        return addFile(UserContextHolder.currentTenantId(), datasetId, filename, bytes);
    }

    KnowledgeDocumentEntity addFile(String tenantId, String datasetId, String filename, byte[] bytes) {
        return addFile(tenantId, datasetId, filename, bytes, null);
    }

    KnowledgeDocumentEntity addFile(
            String tenantId, String datasetId, String filename, byte[] bytes, ProcessRule override) {
        datasetService.require(tenantId, datasetId);
        return submit(
                tenantId, datasetId, filename, "file", extractor.parseFile(bytes, filename), bytes, override, true);
    }

    KnowledgeService.ChunkPreview preview(byte[] bytes, String filename, ProcessRule processRule, int limit) {
        ProcessRule effectiveRule = processRule == null ? ProcessRule.naive() : processRule;
        int previewLimit = limit <= 0 ? DEFAULT_PREVIEW_LIMIT : Math.min(limit, MAX_PREVIEW_LIMIT);
        ParsedDocument parsed = extractor.parseFile(bytes, filename);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("documentName", filename);
        metadata.put("source", "preview");
        List<Chunk> chunks = structuredChunker.chunk(parsed, effectiveRule, metadata);

        List<KnowledgeService.ChunkPreview.ChunkView> preview = new ArrayList<>(Math.min(chunks.size(), previewLimit));
        for (int index = 0; index < chunks.size() && index < previewLimit; index++) {
            Chunk chunk = chunks.get(index);
            String content = chunk.getContent() == null ? "" : chunk.getContent();
            preview.add(new KnowledgeService.ChunkPreview.ChunkView(
                    index + 1, content, chunk.tokenCount(), chunk.getMetadata()));
        }
        return new KnowledgeService.ChunkPreview(
                parsed.getParser(),
                parsed.getMediaType(),
                parsed.pageCount(),
                parsed.getBlocks().size(),
                parsed.getWarnings(),
                chunks.size(),
                preview);
    }

    KnowledgeDocumentEntity ingest(String datasetId, String name, String sourceType, String extractedText) {
        return submit(
                UserContextHolder.currentTenantId(),
                datasetId,
                name,
                sourceType,
                plainDocument(name, sourceType, extractedText),
                null,
                null,
                false);
    }

    private KnowledgeDocumentEntity submit(
            String tenantId,
            String datasetId,
            String name,
            String sourceType,
            ParsedDocument parsed,
            byte[] bytes,
            ProcessRule override,
            boolean allowAsync) {
        DatasetEntity dataset = datasetService.require(tenantId, datasetId);
        DatasetDefinitionFactory.requireEmbeddingModelFor(
                dataset.getIndexingTechnique(), dataset.getEmbeddingModelId());
        ProcessRule rule = override == null ? datasetService.processRule(dataset) : override;
        String ruleJson = JsonUtils.toJson(rule);
        String checksum = sha256(bytes == null ? parsed.text().getBytes(StandardCharsets.UTF_8) : bytes);
        boolean async = allowAsync && ingestionQueue != null && queueMapper != null;
        String key = sha256(JsonUtils.toJson(List.of(
                        dataset.getTenantId(),
                        datasetId,
                        sourceType,
                        String.valueOf(parsed.getParser()),
                        checksum,
                        ruleJson))
                .getBytes(StandardCharsets.UTF_8));
        if (async) {
            KnowledgeDocumentEntity existing = queuedDocument(dataset, key);
            if (existing != null) return existing;
            KnowledgeDocumentEntity duplicate =
                    documentMapper.selectOne(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                            .eq(KnowledgeDocumentEntity::getTenantId, dataset.getTenantId())
                            .eq(KnowledgeDocumentEntity::getDatasetId, datasetId)
                            .eq(KnowledgeDocumentEntity::getSourceChecksum, checksum)
                            .eq(KnowledgeDocumentEntity::getSourceType, sourceType)
                            .eq(KnowledgeDocumentEntity::getParserName, parsed.getParser())
                            .eq(KnowledgeDocumentEntity::getProcessRuleJson, ruleJson)
                            .ne(KnowledgeDocumentEntity::getStatus, DocumentStatus.FAILED)
                            .eq(KnowledgeDocumentEntity::getSegmentsModified, false)
                            .last("LIMIT 1"));
            if (duplicate != null) return duplicate;
        }
        String extractedText = parsed.text();
        KnowledgeDocumentEntity document = createDocument(
                dataset, name, sourceType, extractedText, async ? DocumentStatus.PENDING : DocumentStatus.PARSING);
        document.setSourceChecksum(checksum);
        document.setProcessRuleJson(ruleJson);
        document.setSegmentsModified(false);
        if (bytes != null) {
            document.setSourceDataBase64(Base64.getEncoder().encodeToString(bytes));
            document.setFileSize((long) bytes.length);
        }
        applyParseDiagnostics(document, parsed);
        documentMapper.insert(document);
        // Avoid re-writing multi-megabyte source columns on every status transition.
        document.setSourceDataBase64(null);
        document.setParsedDocumentJson(null);
        try {
            boolean needsOcr = rule.isOcrEnabled()
                    && bytes != null
                    && parsed.getBlocks().stream().anyMatch(DocumentBlock::needsOcr);
            if (async && needsOcr) return enqueue(dataset, document, parsed, key);
            if (needsOcr) recognize(document, parsed, bytes);
            if (parsed.text().isBlank()) {
                throw new IllegalArgumentException("未提取到可索引的文字。扫描件或图片请开启 OCR 并检查插件配置。");
            }
            if (async) return enqueue(dataset, document, parsed, key);
            updateStatus(document, DocumentStatus.CHUNKING);
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("documentName", name);
            metadata.put("source", sourceType);
            List<Chunk> chunks = structuredChunker.chunk(parsed, rule, metadata);
            updateStatus(document, DocumentStatus.INDEXING);
            int segmentCount = indexingService.index(dataset, document, chunks);
            document.setSegmentCount(segmentCount);
            updateStatus(document, DocumentStatus.COMPLETED);
            datasetService.applyCountChange(dataset, DatasetCountChange.documentAdded(segmentCount));
        } catch (Exception exception) {
            log.warn("Ingestion failed for document {} in dataset {}", document.getId(), datasetId, exception);
            document.setErrorMessage(exception.getMessage());
            updateStatus(document, DocumentStatus.FAILED);
        }
        return document;
    }

    private void recognize(KnowledgeDocumentEntity document, ParsedDocument parsed, byte[] bytes) {
        DocumentOcrProcessor.enrich(
                ocr, document.getTenantId(), UserContextHolder.currentUserId(), parsed, bytes, progress -> {
                    document.setWordCount(progress.text().length());
                    applyParseDiagnostics(document, progress);
                    updateOwned(document);
                    document.setParsedDocumentJson(null);
                });
    }

    private KnowledgeDocumentEntity queuedDocument(DatasetEntity dataset, String key) {
        var task = queueMapper.selectOne(new LambdaQueryWrapper<DocumentIngestQueueEntity>()
                .select(DocumentIngestQueueEntity::getDocumentId)
                .eq(DocumentIngestQueueEntity::getTenantId, dataset.getTenantId())
                .eq(DocumentIngestQueueEntity::getDatasetId, dataset.getId())
                .eq(DocumentIngestQueueEntity::getIdempotencyKey, key));
        if (task == null) return null;
        return documentMapper.selectOne(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getTenantId, dataset.getTenantId())
                .eq(KnowledgeDocumentEntity::getDatasetId, dataset.getId())
                .eq(KnowledgeDocumentEntity::getId, task.getDocumentId()));
    }

    private KnowledgeDocumentEntity enqueue(
            DatasetEntity dataset, KnowledgeDocumentEntity document, ParsedDocument parsedDocument, String key) {
        String datasetId = dataset.getId();
        String name = document.getName();
        String sourceType = document.getSourceType();
        String extractedText = parsedDocument.text();
        DocumentIngestQueueEntity queuedDocument = new DocumentIngestQueueEntity();
        queuedDocument.setDocumentId(document.getId());
        queuedDocument.setUserId(UserContextHolder.currentUserId());
        queuedDocument.setDatasetId(datasetId);
        queuedDocument.setTenantId(dataset.getTenantId());
        queuedDocument.setFilename(name);
        queuedDocument.setSourceType(sourceType);
        queuedDocument.setRawText(extractedText);
        queuedDocument.setParsedDocumentJson(JsonUtils.toJson(parsedDocument));
        queuedDocument.setRetryCount(0);
        queuedDocument.setIdempotencyKey(key);
        queuedDocument.setStatus(IngestionJobStatus.READY);
        LocalDateTime now = LocalDateTime.now();
        queuedDocument.setCreatedAt(now);
        queuedDocument.setUpdatedAt(now);
        try {
            queueMapper.insert(queuedDocument);
        } catch (org.springframework.dao.DuplicateKeyException conflict) {
            KnowledgeDocumentEntity existing = queuedDocument(dataset, key);
            if (existing == null) throw conflict;
            documentMapper.delete(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                    .eq(KnowledgeDocumentEntity::getTenantId, dataset.getTenantId())
                    .eq(KnowledgeDocumentEntity::getId, document.getId()));
            return existing;
        }

        ingestionQueue.enqueue(new DocumentIngestionTask(dataset.getTenantId(), document.getId(), 0));
        log.info("Queued async ingestion for document '{}' (id={}) into dataset {}", name, document.getId(), datasetId);
        return document;
    }

    private static ParsedDocument plainDocument(String name, String parser, String text) {
        String value = text == null ? "" : text;
        return ParsedDocument.builder()
                .filename(name)
                .parser(parser)
                .blocks(
                        value.isBlank()
                                ? List.of()
                                : List.of(DocumentBlock.builder()
                                        .index(0)
                                        .type(BlockType.PARAGRAPH)
                                        .text(value)
                                        .build()))
                .build();
    }

    private KnowledgeDocumentEntity createDocument(
            DatasetEntity dataset, String name, String sourceType, String extractedText, DocumentStatus initialStatus) {
        KnowledgeDocumentEntity document = new KnowledgeDocumentEntity();
        document.setTenantId(dataset.getTenantId());
        document.setDatasetId(dataset.getId());
        document.setName(name);
        document.setSourceType(sourceType);
        document.setStatus(initialStatus);
        document.setEnabled(Boolean.TRUE);
        document.setWordCount(extractedText == null ? 0 : extractedText.length());
        return document;
    }

    private void updateStatus(KnowledgeDocumentEntity document, DocumentStatus status) {
        document.setStatus(status);
        updateOwned(document);
    }

    private static void applyParseDiagnostics(KnowledgeDocumentEntity document, ParsedDocument parsed) {
        if (parsed == null) return;
        document.setParserName(parsed.getParser());
        document.setMediaType(parsed.getMediaType());
        document.setPageCount(parsed.pageCount());
        document.setBlockCount(
                parsed.getBlocks() == null ? 0 : parsed.getBlocks().size());
        document.setParseWarningsJson(JsonUtils.toJson(parsed.getWarnings()));
        document.setParsedDocumentJson(JsonUtils.toJson(parsed));
    }

    KnowledgeDocumentEntity reparse(String datasetId, String documentId, byte[] sourceBytes) {
        return reparse(UserContextHolder.currentTenantId(), datasetId, documentId, sourceBytes);
    }

    KnowledgeDocumentEntity reparse(String tenantId, String datasetId, String documentId, byte[] sourceBytes) {
        DatasetEntity dataset = datasetService.require(tenantId, datasetId);
        DatasetDefinitionFactory.requireEmbeddingModelFor(
                dataset.getIndexingTechnique(), dataset.getEmbeddingModelId());
        KnowledgeDocumentEntity document = documentMapper.selectOne(new LambdaQueryWrapper<KnowledgeDocumentEntity>()
                .eq(KnowledgeDocumentEntity::getTenantId, dataset.getTenantId())
                .eq(KnowledgeDocumentEntity::getDatasetId, datasetId)
                .eq(KnowledgeDocumentEntity::getId, documentId)
                .last("FOR UPDATE"));
        if (document == null) return null;
        int oldCount = document.getSegmentCount() == null ? 0 : document.getSegmentCount();
        boolean failed = document.getStatus() == DocumentStatus.FAILED;
        if (!failed && document.getStatus() != DocumentStatus.COMPLETED) {
            throw new IllegalStateException("文档处理中，请稍后重试。");
        }
        if (Boolean.TRUE.equals(document.getSegmentsModified())) {
            throw new PlatformException("document_manually_modified", "此文档有人工修订。为保留现有分段，请将原文件作为新文档导入。", null);
        }
        if (failed && queueMapper != null) {
            var queued = new LambdaQueryWrapper<DocumentIngestQueueEntity>()
                    .eq(DocumentIngestQueueEntity::getTenantId, tenantId)
                    .eq(DocumentIngestQueueEntity::getDocumentId, documentId);
            var job = queueMapper.selectOne(queued.last("FOR UPDATE"));
            if (job != null) {
                if (job.getStatus() != IngestionJobStatus.POISONED) {
                    throw new PlatformException("document_busy", "正在排队重试，请稍后查看。", null);
                }
                queueMapper.delete(queued.last(""));
            }
        }
        ProcessRule rule = datasetService.documentRule(dataset, document);
        ParsedDocument parsed = extractor.parseFile(sourceBytes, document.getName());
        if (rule.isOcrEnabled() && document.getProcessRuleJson() != null) {
            // Reuse recognized pages when the source is unchanged. Re-embedding never invokes OCR.
            ParsedDocument previous = JsonUtils.parse(
                    documentMapper.selectParsedDocumentJson(tenantId, documentId), ParsedDocument.class);
            if (previous != null
                    && sha256(sourceBytes).equals(document.getSourceChecksum())
                    && previous.getBlocks().stream()
                            .anyMatch(b -> Boolean.TRUE.equals(b.getMetadata().get("ocr")))) {
                parsed = previous;
            }
            try {
                recognize(document, parsed, sourceBytes);
            } catch (RuntimeException e) {
                if (!failed) throw e;
                document.setErrorMessage(e.getMessage());
                updateOwned(document);
                return document;
            }
        }
        applyParseDiagnostics(document, parsed);
        document.setWordCount(parsed.text().length());
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("documentName", document.getName());
        metadata.put("source", document.getSourceType());
        List<Chunk> chunks = structuredChunker.chunk(parsed, rule, metadata);
        if (!failed && document.getSegmentsModified() == null) {
            indexingService.requireUnmodified(dataset, document, chunks);
        }
        int count = indexingService.index(dataset, document, chunks);
        document.setSegmentCount(count);
        document.setStatus(DocumentStatus.COMPLETED);
        document.setErrorMessage("");
        updateOwned(document);
        datasetService.applyCountChange(dataset, new DatasetCountChange(failed ? 1 : 0, count - oldCount));
        return document;
    }

    private static String sha256(byte[] bytes) {
        try {
            return java.util.HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes == null ? new byte[0] : bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void updateOwned(KnowledgeDocumentEntity document) {
        documentMapper.update(
                document,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KnowledgeDocumentEntity>()
                        .eq(KnowledgeDocumentEntity::getTenantId, document.getTenantId())
                        .eq(KnowledgeDocumentEntity::getId, document.getId()));
    }
}
