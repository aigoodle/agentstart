import type { RagPolicy } from '../knowledge-hub/types';
import { qs, type HttpCore } from './core';

export type EvalObject = Record<string, unknown>;
export type EvalTarget = 'RAG' | 'WORKFLOW' | 'CHATFLOW' | 'AGENT' | 'OFFLINE';
export interface EvalAppAssertions {
  status?: string;
  outputEquals?: EvalObject;
  outputTolerance?: Record<string, number>;
  outputSchema?: EvalObject;
  answerContains?: string[];
  answerExcludes?: string[];
  answerEquals?: string;
  referenceAnswer?: string;
  requiredNodeKeys?: string[];
  forbiddenNodeKeys?: string[];
  branchHandles?: Record<string, string>;
  requiredTools?: string[];
  forbiddenTools?: string[];
  toolCounts?: Record<string, number>;
  toolArguments?: Record<string, EvalObject>;
  maxLatencyMs?: number;
  requireCitation?: boolean;
}
export interface EvalCase {
  caseKey: string;
  tags?: string[];
  severity?: string;
  input: {
    query?: string;
    /** Ordered user prompts executed before the final query, separate from fixed messages. */
    turns?: string[];
    variables?: EvalObject;
    metadataFilter?: EvalObject;
    messages?: {role: 'user' | 'assistant'; content: string}[];
  };
  expected: {
    retrieval?: {mode: 'ANSWERABLE' | 'UNANSWERABLE' | 'NOT_APPLICABLE'; evidenceIds?: string[]; nodeKey?: string};
    app?: EvalAppAssertions & {priorTurns?: EvalAppAssertions[]};
  };
}
export interface EvalVersion {
  id: string;
  version: number;
  caseCount: number;
  hash: string;
  createdAt: string;
}
export interface EvalSetDraft { name: string; description?: string; cases: EvalCase[] }
export interface EvalSet extends Omit<EvalSetDraft, 'cases'> {
  id: string;
  revision: number;
  caseCount: number;
  versions: EvalVersion[];
  cases?: EvalCase[];
  createdAt: string;
  updatedAt: string;
}
export interface EvalPlan {
  name: string;
  versionId: string;
  targetType: EvalTarget;
  datasetId?: string;
  datasetIds?: string[];
  retrievalNodeId?: string;
  appId?: string;
  targetVersionId?: string;
  topK: number;
  repeats: number;
  baselineId?: string;
  policy?: RagPolicy;
  observations?: Record<string, EvalObservation | EvalObservation[]>;
  mocks?: EvalObject;
  inputMap?: EvalObject;
  evidenceMap?: EvalObject;
  nodeMap?: EvalObject;
  rules?: EvalObject;
  judge?: {modelId: string; rubric: string};
  timeoutSeconds?: number;
  maxCalls?: number;
}
export interface EvalContract {
  inputs?: EvalObject[];
  outputs?: EvalObject[];
  nodes?: { nodeId: string; nodeType: string; title: string }[];
}
export interface EvalValidation { contract?: EvalContract; planHash: string; plannedCount: number; estimatedCalls?: number; warnings: string[]; chargeable: boolean }
export interface EvalObservation extends EvalObject {
  priorTurns?: EvalObservation[];
  status?: string;
  answer?: string;
  outputs?: EvalObject;
  retrieved?: unknown[];
  nodeKeys?: string[];
  toolAttempts?: EvalObject[];
}
export interface EvalCheck { rule: string; path: string; passed: boolean | null; message: string }
type Metrics = Partial<Record<string, number | null>>;
export interface EvalScore {
  note?: string;
  verdict: 'PASS' | 'FAIL' | 'UNJUDGED';
  passed: boolean | null;
  critical: boolean;
  checks: EvalCheck[];
  metrics: Metrics;
  missingEvidenceIds?: string[];
}
interface Recommendation {
  recommendation: 'PASS' | 'BLOCK' | 'REVIEW';
  reasons: string[];
}
export interface EvalSummary extends Recommendation {
  calibration?: {reviewed: number; machineCount: number; machineAgreed: number; judgeCount: number; judgeAgreed: number};
  total: number;
  succeeded: number;
  judged: number;
  passed: number;
  failed: number;
  unjudged: number;
  criticalFailures: number;
  passRate: number | null;
  allPassRate?: number | null;
  flipRate?: number | null;
  metrics: Metrics;
  coverage?: Record<string, { applicable: number; measured: number }>;
  p50Ms?: number | null;
  p95Ms?: number | null;
  tokens?: number | null;
  judgeTokens?: number | null;
  cost?: number | null;
}
export interface EvalRun {
  operation?: string;
  targetHash?: string;
  id: string;
  name: string;
  plan: EvalPlan;
  createdAt: string;
  updatedAt: string;
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'PARTIAL' | 'CANCELLED' | 'FAILED';
  plannedCount: number;
  completedCount: number;
  summary?: EvalSummary;
  baseline: boolean;
  error?: string;
}
export interface EvalReview { decision: 'PASS' | 'FAIL'; reason: string }
export interface EvalItem {
  id: string;
  runId: string;
  caseKey: string;
  repeatNo: number;
  testCase: EvalCase;
  observation?: EvalObservation;
  score?: EvalScore;
  machineScore?: EvalScore;
  status: 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'ERROR' | 'CANCELLED';
  error?: string;
  reviews?: (EvalReview & {author: string; createdAt: string})[];
}
export type EvalChange = 'REGRESSED' | 'FIXED' | 'STILL_FAILED' | 'STILL_PASSED' | 'UNJUDGED';
export interface EvalComparison extends Recommendation {
  passRateDelta95?: {low:number; high:number; cases:number};
  exploratory?: boolean;
  regressed: number;
  fixed: number;
  stillFailed: number;
  stillPassed: number;
  unjudged: number;
  pairs: {caseKey: string; repeatNo: number; change: EvalChange}[];
  baseline: EvalSummary;
  candidate: EvalSummary;
  deltas: Metrics;
}

export function createEvaluationsNamespace(core: HttpCore) {
  const encode = encodeURIComponent;
  const get = <T>(path: string) => core.request<T>('/eval/' + path);
  const write = <T>(path: string, data: unknown = {}, method = 'POST') =>
    core.request<T>('/eval/' + path, {method, body: JSON.stringify(data)});
  return {
    listSets: () => get<EvalSet[]>('sets'),
    getSet: (id: string) => get<EvalSet>('sets/' + encode(id)),
    createSet: (draft: EvalSetDraft) => write<EvalSet>('sets', draft),
    saveSet: (id: string, draft: EvalSetDraft & {revision: number}) => write<EvalSet>('sets/' + encode(id), draft, 'PUT'),
    freeze: (id: string, revision: number) => write<EvalSet>('sets/' + encode(id) + '/versions', {revision}),
    version: (id: string) => get<EvalVersion & {cases: EvalCase[]}>('versions/' + encode(id)),
    contract: (target: Pick<EvalPlan, 'targetType' | 'appId' | 'targetVersionId' | 'mocks' | 'datasetIds' | 'retrievalNodeId'>) =>
      write<EvalContract>('targets/contract', target),
    validate: (plan: EvalPlan) => write<EvalValidation>('plans/validate', plan),
    start: (plan: EvalPlan & {planHash: string; requestId: string}) => write<EvalRun>('runs', plan),
    listRuns: () => get<EvalRun[]>('runs'),
    getRun: (id: string) => get<EvalRun>('runs/' + encode(id)),
    items: (id: string) => get<EvalItem[]>('runs/' + encode(id) + '/items'),
    cancel: (id: string) => write<EvalRun>('runs/' + encode(id) + '/cancel'),
    retryErrors: (id: string, requestId: string) => write<EvalRun>('runs/' + encode(id) + '/retry-errors', { requestId }),
    rescore: (id: string, patch: {rules?: EvalObject; judge?: EvalPlan['judge'] | null; requestId: string}) =>
      write<EvalRun>('runs/' + encode(id) + '/rescore', patch),
    acceptBaseline: (id: string) => write<EvalRun>('runs/' + encode(id) + '/accept-baseline'),
    compare: (id: string, baselineId: string) =>
      get<EvalComparison>('runs/' + encode(id) + '/compare' + qs({baselineId})),
    review: (itemId: string, data: EvalReview) => write<EvalItem>('items/' + encode(itemId) + '/reviews', data),
  };
}
export type EvaluationsNamespace = ReturnType<typeof createEvaluationsNamespace>;
