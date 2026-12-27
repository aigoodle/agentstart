/**
 * `client.knowledge` — dataset / document / segment / retrieval REST layer
 * (`/datasets/...`). Methods return the backend's raw wire rows; the
 * knowledge-hub adapter maps them into the hub's view types.
 */
import type { ChunkPreview, ProcessRule } from '../knowledge-hub/types';
import type { RagCapabilities, RagPolicy, RagResult, RetrieveRequest } from '../knowledge-hub/types';
import { qs, type HttpCore } from './core';

/** Raw dataset row as the backend returns it. */
export interface DatasetWire {
  id: string;
  name: string;
  description?: string;
  tenantId?: string;
  documentCount?: number;
  segmentCount?: number;
  indexingTechnique?: string;
  updatedAt?: string;
  processRuleJson?: string;
  [k: string]: unknown;
}

/** Raw document row. */
export interface DocumentWire {
  id: string;
  name: string;
  sourceType?: string;
  processRuleJson?: string;
  segmentCount?: number;
  hitCount?: number;
  errorMessage?: string;
  wordCount?: number;
  createdAt?: string;
  updatedAt?: string;
  status?: string;
  enabled?: boolean;
  parserName?: string;
  mediaType?: string;
  pageCount?: number;
  blockCount?: number;
  parseWarningsJson?: unknown;
  fileSize?: number;
  [k: string]: unknown;
}

/** Raw segment/chunk row. */
export interface SegmentWire {
  id: string;
  position?: number;
  content?: string;
  tokenCount?: number;
  enabled?: boolean;
  keywords?: string;
  hitCount?: number;
  [k: string]: unknown;
}

/** Raw retrieval hit. */
export interface RetrieveHitWire {
  segmentId: string;
  content: string;
  position?: number;
  score?: number;
  datasetId?: string;
  documentId?: string;
  documentName?: string;
  vectorScore?: number;
  keywordScore?: number;
  metadata?: Record<string, unknown>;
  [k: string]: unknown;
}
/** Raw recall-history row. */
export interface RecallHistoryWire {
  id: string;
  query: string;
  method?: string;
  hitCount?: number;
  createdAt?: string;
  [k: string]: unknown;
}

export interface IndexVersionWire {
  id: string;
  version: string;
  status: 'REBUILDING' | 'READY' | 'ACTIVE' | 'RETIRED' | 'FAILED';
  embeddingModelVersion?: string;
  chunkingRuleVersion?: string;
  contentChecksum?: string;
  documentCount?: number;
  segmentCount?: number;
  createdAt?: string;
  errorMessage?: string;
}

export interface IngestionJobWire {
  documentId: string;
  datasetId: string;
  filename?: string;
  status?: string;
  retryCount?: number;
  lastError?: string;
  updatedAt?: string;
}

export interface RetrievalEvaluationReportWire {
  datasetName: string;
  datasetVersion: string;
  experimentName: string;
  topK: number;
  evaluatedAt: string;
  metrics: Record<string, number>;
  cases: Array<Record<string, unknown>>;
  configuration: Record<string, string>;
}

export interface KnowledgeNamespace {
  // datasets
  /** GET /datasets — `tenantId` is an optional backend-side filter. */
  listDatasets(tenantId?: string): Promise<DatasetWire[]>;
  getDataset(id: string): Promise<DatasetWire>;
  createDataset(req: Record<string, unknown>): Promise<DatasetWire>;
  updateDataset(id: string, patch: Record<string, unknown>): Promise<DatasetWire>;
  deleteDataset(id: string): Promise<void>;

  // documents
  listDocuments(datasetId: string): Promise<DocumentWire[]>;
  getDocument(datasetId: string, docId: string): Promise<DocumentWire>;
  uploadDocument(datasetId: string, file: File, rule?: ProcessRule): Promise<DocumentWire>;
  deleteDocument(datasetId: string, docId: string): Promise<void>;
  setDocumentEnabled(datasetId: string, docId: string, enabled: boolean): Promise<DocumentWire>;
  getParsedDocument(datasetId: string, docId: string): Promise<unknown>;
  reparseDocument(datasetId: string, docId: string): Promise<DocumentWire>;
  previewChunks(file: File, rule: ProcessRule, limit?: number): Promise<ChunkPreview>;

  // segments
  listSegments(
    datasetId: string,
    docId: string,
    page?: number,
    pageSize?: number,
  ): Promise<SegmentWire[]>;
  updateSegment(
    datasetId: string,
    docId: string,
    segId: string,
    content: string,
  ): Promise<SegmentWire>;
  deleteSegment(datasetId: string, docId: string, segId: string): Promise<void>;
  setSegmentEnabled(
    datasetId: string,
    docId: string,
    segId: string,
    enabled: boolean,
  ): Promise<SegmentWire>;
  appendSegment(datasetId: string, docId: string, content: string): Promise<SegmentWire>;

  // retrieval
  retrieve(datasetId: string, req: RetrieveRequest): Promise<RetrieveHitWire[]>;
  retrieveRag(datasetId: string, req: { query: string; conversationId?: string; policy?: RagPolicy; metadataFilter?: Record<string, unknown> }): Promise<RagResult>;
  getRagCapabilities(): Promise<RagCapabilities>;
  listRecallHistory(datasetId: string, limit?: number): Promise<RecallHistoryWire[]>;
  listIndexVersions(datasetId: string): Promise<IndexVersionWire[]>;
  beginIndexVersion(datasetId: string, request: Record<string, unknown>): Promise<IndexVersionWire>;
  activateIndexVersion(datasetId: string, versionId: string): Promise<void>;
  evaluate(datasetId: string, request: Record<string, unknown>): Promise<RetrievalEvaluationReportWire>;
  listPoisonedIngestionJobs(datasetId: string): Promise<IngestionJobWire[]>;
  replayIngestionJob(datasetId: string, documentId: string): Promise<boolean>;
}

// Synchronous ingestion can recognize up to 20 pages. Reparse uses the stored rule.
const OCR_REQUEST_TIMEOUT_MS = 20 * 60 * 1000;

export function createKnowledgeNamespace(core: HttpCore): KnowledgeNamespace {
  function multipart(file: File, rule?: ProcessRule) {
    const form = new FormData();
    form.append('file', file);
    if (rule) form.append('rule', new Blob([JSON.stringify(rule)], { type: 'application/json' }));
    return form;
  }
  function docs(datasetId: string): string {
    return `/datasets/${encodeURIComponent(datasetId)}/documents`;
  }
  function segments(datasetId: string, docId: string): string {
    return `${docs(datasetId)}/${encodeURIComponent(docId)}/segments`;
  }

  return {
    listDatasets: async (tenantId) =>
      core.request<DatasetWire[]>(`/datasets${qs({ tenantId })}`),
    getDataset: (id) => core.request<DatasetWire>(`/datasets/${encodeURIComponent(id)}`),
    createDataset: (req) =>
      core.request<DatasetWire>('/datasets', {
        method: 'POST',
        body: JSON.stringify(req),
      }),
    updateDataset: (id, patch) =>
      core.request<DatasetWire>(`/datasets/${encodeURIComponent(id)}`, {
        method: 'PUT',
        body: JSON.stringify(patch),
      }),
    deleteDataset: (id) =>
      core.request<void>(`/datasets/${encodeURIComponent(id)}`, { method: 'DELETE' }),

    listDocuments: (datasetId) => core.request<DocumentWire[]>(docs(datasetId)),
    getDocument: (datasetId, docId) =>
      core.request<DocumentWire>(`${docs(datasetId)}/${encodeURIComponent(docId)}`),
    uploadDocument: (datasetId, file, rule) =>
      core.upload<DocumentWire>(
        `${docs(datasetId)}/upload`, multipart(file, rule),
        rule?.ocrEnabled ? { timeoutMs: OCR_REQUEST_TIMEOUT_MS } : undefined,
      ),
    deleteDocument: (datasetId, docId) =>
      core.request<void>(`${docs(datasetId)}/${encodeURIComponent(docId)}`, {
        method: 'DELETE',
      }),
    setDocumentEnabled: (datasetId, docId, enabled) =>
      core.request<DocumentWire>(`${docs(datasetId)}/${encodeURIComponent(docId)}/enabled`, {
        method: 'PUT',
        body: JSON.stringify({ enabled }),
      }),
    getParsedDocument: (datasetId, docId) =>
      core.request(`${docs(datasetId)}/${encodeURIComponent(docId)}/parsed`),
    reparseDocument: (datasetId, docId) =>
      core.request<DocumentWire>(
        `${docs(datasetId)}/${encodeURIComponent(docId)}/reparse`,
        { method: 'POST' },
        { timeoutMs: OCR_REQUEST_TIMEOUT_MS },
      ),
    previewChunks: (file, rule, limit = 10) =>
      core.upload<ChunkPreview>(`/datasets/preview-chunks${qs({ limit })}`, multipart(file, { ...rule, ocrEnabled: false })),
    listSegments: (datasetId, docId, page = 1, pageSize = 20) =>
      core.request<SegmentWire[]>(
        `${segments(datasetId, docId)}${qs({ page, pageSize })}`,
      ),
    updateSegment: (datasetId, docId, segId, content) =>
      core.request<SegmentWire>(`${segments(datasetId, docId)}/${encodeURIComponent(segId)}`, {
        method: 'PUT',
        body: JSON.stringify({ content }),
      }),
    deleteSegment: (datasetId, docId, segId) =>
      core.request<void>(`${segments(datasetId, docId)}/${encodeURIComponent(segId)}`, {
        method: 'DELETE',
      }),
    setSegmentEnabled: (datasetId, docId, segId, enabled) =>
      core.request<SegmentWire>(
        `${segments(datasetId, docId)}/${encodeURIComponent(segId)}/enabled`,
        { method: 'PUT', body: JSON.stringify({ enabled }) },
      ),
    appendSegment: (datasetId, docId, content) =>
      core.request<SegmentWire>(segments(datasetId, docId), {
        method: 'POST',
        body: JSON.stringify({ content }),
      }),

    retrieve: (datasetId, req) =>
      core.request<RetrieveHitWire[]>(
        `/datasets/${encodeURIComponent(datasetId)}/retrieve`,
        {
          method: 'POST',
          body: JSON.stringify({
            method: req.method,
            query: req.query,
            topK: req.topK ?? 10,
            scoreThreshold: req.scoreThreshold,
            vectorWeight: req.vectorWeight,
            rerankEnabled: req.rerankEnabled,
            rerankModelId: req.rerankModelId,
            metadataFilter: req.metadataFilter,
          }),
        },
      ),
    retrieveRag: (datasetId, req) =>
      core.request<RagResult>(`/datasets/${encodeURIComponent(datasetId)}/rag/retrieve`, {
        method: 'POST', body: JSON.stringify(req),
      }),
    getRagCapabilities: () => core.request<RagCapabilities>('/datasets/rag/capabilities'),
    listRecallHistory: (datasetId, limit = 20) =>
      core.request<RecallHistoryWire[]>(
        `/datasets/${encodeURIComponent(datasetId)}/hit-testing/history${qs({ limit })}`,
      ),
    listIndexVersions: (datasetId) =>
      core.request<IndexVersionWire[]>(`/datasets/${encodeURIComponent(datasetId)}/rag/index-versions`),
    beginIndexVersion: (datasetId, request) =>
      core.request<IndexVersionWire>(`/datasets/${encodeURIComponent(datasetId)}/rag/index-versions`, {
        method: 'POST', body: JSON.stringify(request),
      }),
    activateIndexVersion: (datasetId, versionId) =>
      core.request<void>(`/datasets/${encodeURIComponent(datasetId)}/rag/index-versions/${encodeURIComponent(versionId)}/activate`, { method: 'POST' }),
    evaluate: (datasetId, request) =>
      core.request<RetrievalEvaluationReportWire>(`/datasets/${encodeURIComponent(datasetId)}/rag/evaluate`, {
        method: 'POST', body: JSON.stringify(request),
      }),
    listPoisonedIngestionJobs: (datasetId) =>
      core.request<IngestionJobWire[]>(`/datasets/${encodeURIComponent(datasetId)}/ingestion-jobs/poisoned`),
    replayIngestionJob: (datasetId, documentId) =>
      core.request<boolean>(`/datasets/${encodeURIComponent(datasetId)}/ingestion-jobs/${encodeURIComponent(documentId)}/replay`, { method: 'POST' }),
  };
}
