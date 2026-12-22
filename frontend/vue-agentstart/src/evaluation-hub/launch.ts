import { inject, type InjectionKey } from 'vue';
import type { RagPolicy, RagResult } from '../knowledge-hub/types';

export interface EvaluationContext {
  appId?: string;
  datasetId?: string;
  policy?: RagPolicy;
  query?: string;
  response?: string;
  evidence?: RagResult['evidence'];
  /** Existing RAG quick-evaluation JSON, to review before saving. */
  importText?: string;
}

/** The host opts in to evaluation shortcuts. No queries or answers go into browser history. */
export const EvaluationLauncher: InjectionKey<(context: EvaluationContext) => void> = Symbol('EvaluationLauncher');
export const useEvaluationLauncher = () => inject(EvaluationLauncher, null);
