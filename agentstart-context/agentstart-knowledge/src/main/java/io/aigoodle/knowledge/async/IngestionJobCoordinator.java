package io.aigoodle.knowledge.async;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.knowledge.enums.IngestionJobStatus;
import io.aigoodle.knowledge.mapper.DocumentIngestQueueMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Database-backed lease, retry/backoff and poison-document coordinator. */
public class IngestionJobCoordinator {
    private final DocumentIngestQueueMapper mapper;
    private final Duration leaseDuration;
    private final Duration baseBackoff;
    private final int maxAttempts;

    public IngestionJobCoordinator(
            DocumentIngestQueueMapper mapper, Duration leaseDuration, Duration baseBackoff, int maxAttempts) {
        this.mapper = mapper;
        this.leaseDuration = leaseDuration;
        this.baseBackoff = baseBackoff;
        this.maxAttempts = maxAttempts;
    }

    public boolean claim(String tenantId, String documentId, String workerId) {
        LocalDateTime now = LocalDateTime.now();
        return mapper.update(
                        null,
                        new LambdaUpdateWrapper<DocumentIngestQueueEntity>()
                                .set(DocumentIngestQueueEntity::getStatus, IngestionJobStatus.CLAIMED)
                                .set(DocumentIngestQueueEntity::getClaimedBy, workerId)
                                .set(DocumentIngestQueueEntity::getLeaseExpiresAt, now.plus(leaseDuration))
                                .eq(DocumentIngestQueueEntity::getTenantId, tenantId)
                                .eq(DocumentIngestQueueEntity::getDocumentId, documentId)
                                .and(w -> w.in(
                                                DocumentIngestQueueEntity::getStatus,
                                                IngestionJobStatus.READY,
                                                IngestionJobStatus.RETRY_WAIT)
                                        .or(expired -> expired.eq(
                                                        DocumentIngestQueueEntity::getStatus,
                                                        IngestionJobStatus.CLAIMED)
                                                .le(DocumentIngestQueueEntity::getLeaseExpiresAt, now)))
                                .and(w -> w.isNull(DocumentIngestQueueEntity::getNextAttemptAt)
                                        .or()
                                        .le(DocumentIngestQueueEntity::getNextAttemptAt, now)))
                == 1;
    }

    /** The conditional update fences stale workers and locks the job during related document writes. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean withLease(DocumentIngestQueueEntity task, Runnable updateDocument) {
        return checkpoint(task, null, null, updateDocument);
    }

    public boolean renew(DocumentIngestQueueEntity task) {
        return renew(task, null, null);
    }

    /** Commit one completed page independently, before dispatching the next billable OCR request. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean checkpoint(
            DocumentIngestQueueEntity task, String parsedJson, String rawText, Runnable updateDocument) {
        if (!renew(task, parsedJson, rawText)) return false;
        updateDocument.run();
        return true;
    }

    private boolean renew(DocumentIngestQueueEntity task, String parsedJson, String rawText) {
        LocalDateTime now = LocalDateTime.now();
        var update = new LambdaUpdateWrapper<DocumentIngestQueueEntity>()
                .eq(DocumentIngestQueueEntity::getTenantId, task.getTenantId())
                .eq(DocumentIngestQueueEntity::getDocumentId, task.getDocumentId())
                .eq(DocumentIngestQueueEntity::getStatus, IngestionJobStatus.CLAIMED)
                .eq(DocumentIngestQueueEntity::getClaimedBy, task.getClaimedBy())
                .gt(DocumentIngestQueueEntity::getLeaseExpiresAt, now)
                .set(DocumentIngestQueueEntity::getLeaseExpiresAt, now.plus(leaseDuration))
                .set(DocumentIngestQueueEntity::getUpdatedAt, now)
                .set(parsedJson != null, DocumentIngestQueueEntity::getParsedDocumentJson, parsedJson)
                .set(rawText != null, DocumentIngestQueueEntity::getRawText, rawText);
        return mapper.update(null, update) == 1;
    }

    public IngestionJobStatus recordFailure(String tenantId, String documentId, String error) {
        DocumentIngestQueueEntity job = find(tenantId, documentId);
        if (job == null || job.getStatus() == IngestionJobStatus.POISONED) return IngestionJobStatus.POISONED;
        return recordFailure(job, error, false);
    }

    IngestionJobStatus recordFailure(DocumentIngestQueueEntity job, String error, boolean isolate) {
        int attempts = (job.getRetryCount() == null ? 0 : job.getRetryCount()) + 1;
        IngestionJobStatus status =
                isolate || attempts >= maxAttempts ? IngestionJobStatus.POISONED : IngestionJobStatus.RETRY_WAIT;
        long multiplier = 1L << Math.min(20, Math.max(0, attempts - 1));
        mapper.update(
                null,
                new LambdaUpdateWrapper<DocumentIngestQueueEntity>()
                        .set(DocumentIngestQueueEntity::getRetryCount, attempts)
                        .set(DocumentIngestQueueEntity::getStatus, status)
                        .set(DocumentIngestQueueEntity::getLastError, error)
                        .set(DocumentIngestQueueEntity::getClaimedBy, null)
                        .set(DocumentIngestQueueEntity::getLeaseExpiresAt, null)
                        .set(
                                DocumentIngestQueueEntity::getNextAttemptAt,
                                status == IngestionJobStatus.POISONED
                                        ? null
                                        : LocalDateTime.now().plus(baseBackoff.multipliedBy(multiplier)))
                        .eq(DocumentIngestQueueEntity::getTenantId, job.getTenantId())
                        .eq(DocumentIngestQueueEntity::getDocumentId, job.getDocumentId())
                        .eq(DocumentIngestQueueEntity::getStatus, job.getStatus())
                        .eq(job.getClaimedBy() != null, DocumentIngestQueueEntity::getClaimedBy, job.getClaimedBy()));
        return status;
    }

    /** Explicit operator action; poison jobs are never replayed implicitly. */
    public boolean replay(String tenantId, String documentId) {
        return mapper.update(
                        null,
                        new LambdaUpdateWrapper<DocumentIngestQueueEntity>()
                                .set(DocumentIngestQueueEntity::getStatus, IngestionJobStatus.READY)
                                .set(DocumentIngestQueueEntity::getRetryCount, 0)
                                .set(DocumentIngestQueueEntity::getLastError, null)
                                .set(DocumentIngestQueueEntity::getNextAttemptAt, null)
                                .eq(DocumentIngestQueueEntity::getTenantId, tenantId)
                                .eq(DocumentIngestQueueEntity::getDocumentId, documentId)
                                .eq(DocumentIngestQueueEntity::getStatus, IngestionJobStatus.POISONED))
                == 1;
    }

    public DocumentIngestQueueEntity find(String tenantId, String documentId) {
        return mapper.selectOne(new LambdaQueryWrapper<DocumentIngestQueueEntity>()
                .eq(DocumentIngestQueueEntity::getTenantId, tenantId)
                .eq(DocumentIngestQueueEntity::getDocumentId, documentId)
                .last("LIMIT 1"));
    }

    public List<DocumentIngestQueueEntity> listPoisoned(String tenantId, String datasetId) {
        LambdaQueryWrapper<DocumentIngestQueueEntity> query = new LambdaQueryWrapper<DocumentIngestQueueEntity>()
                .eq(DocumentIngestQueueEntity::getTenantId, tenantId)
                .eq(DocumentIngestQueueEntity::getStatus, IngestionJobStatus.POISONED)
                .orderByDesc(DocumentIngestQueueEntity::getUpdatedAt);
        if (datasetId != null && !datasetId.isBlank()) {
            query.eq(DocumentIngestQueueEntity::getDatasetId, datasetId);
        }
        return mapper.selectList(query);
    }
}
