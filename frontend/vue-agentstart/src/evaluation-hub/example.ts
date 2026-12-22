import cases from '../../../../docs/evaluation-center/cases.jsonl?raw';
import sampleRecords from '../../../../docs/evaluation-center/observations.json?raw';
import type { EvalSetDraft } from '../client';
import { importCases } from './data';

export function exampleSet(): EvalSetDraft {
  return {
    name:'图书馆助手 · 模拟用例',
    description:'5 条虚构数据。冻结后选择离线评分，可分别使用两版模拟记录验证对比报告。',
    cases:importCases(cases),
  };
}
export function exampleRun(version:'baseline'|'candidate') {
  const source=JSON.parse(sampleRecords);
  return {topK:source.topK,observations:source[version]};
}
