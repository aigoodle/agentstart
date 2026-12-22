import type { EvalCase, EvalObject, EvalRun, EvalTarget } from '../client';

export const targetNames: Record<EvalTarget,string> = {
  RAG: '知识库检索', WORKFLOW: '工作流', CHATFLOW: '对话流', AGENT: '智能体', OFFLINE: '离线评分',
};
export const statusNames = {
  QUEUED:'排队中', RUNNING:'执行中', COMPLETED:'已完成', PARTIAL:'部分完成', FAILED:'执行失败',
  ERROR:'执行出错', CANCELLED:'已取消',
};
export const decisionNames = {PASS:'通过', FAIL:'失败', UNJUDGED:'未判定'};
export const recommendationNames = {PASS:'建议通过', BLOCK:'暂缓发布', REVIEW:'待复核'};
export const changes = {REGRESSED:'新增退化', FIXED:'已修复', STILL_FAILED:'持续失败', STILL_PASSED:'持续通过', UNJUDGED:'未判定'};
export const metricNames: Record<string, string> = {
  hitAtK: '命中率', recallAtK:'召回率', precisionAtK:'精确率', mrr:'MRR', ndcgAtK:'nDCG',
  noAnswerRejectionRate:'无答案空返回率', falseRetrievalRate:'误召回率', refusalRate:'正确拒答率',
  falseRefusalRate:'误拒答率', citationCoverage:'引用覆盖率', citationAccuracy:'引用准确率',
  judgeScore:'裁判得分', nodeCoverage:'节点覆盖率',
};
export function running(run?: EvalRun) {
  return run?.status === 'QUEUED' || run?.status === 'RUNNING';
}
export const pretty = (x: unknown) => JSON.stringify(x,null,2) ?? '';
export const caseTitle = (row: EvalCase) => row.input.query || JSON.stringify(row.input.variables ?? {});
export const messageOf = (e: unknown) => e instanceof Error ? e.message : '请求失败，请稍后重试';
export const percent = (x?: number | null) => x == null ? '—' : Number((x * 100).toFixed(1)) + '%';
export function dateOf(value?: string) {
  if (!value) return '';
  const d = new Date(value);
  return Number.isNaN(+d) ? value : d.toLocaleString('zh-CN',{hour12:false,month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit'});
}

export const isRecord = (v: unknown): v is EvalObject => typeof v === 'object' && v !== null && !Array.isArray(v);
export function objectOf(source: string, field: string) {
  if (!source.trim()) return {};
  const error = new Error(field + '应填写 JSON 对象');
  let value;
  try { value = JSON.parse(source); } catch { throw error; }
  if (!isRecord(value)) throw error;
  return value;
}
export function listOf(source: string) {
  return [...new Set(source.split(/[\n,，]+/).map(t => t.trim()).filter(Boolean))];
}
export function validateCase(row: EvalCase, taken: string[] = []) {
  if (!row || typeof row.caseKey !== 'string' || !row.caseKey.trim()) throw new Error('缺少用例编号 caseKey');
  if (row.caseKey !== row.caseKey.trim()) throw new Error('用例编号前后不能有空格');
  if (taken.includes(row.caseKey)) throw new Error('用例编号重复 · ' + row.caseKey);
  if (!isRecord(row.input) || ('query' in row.input && typeof row.input.query !== 'string')) throw new Error('请检查 input.query');
  if (row.input.variables != null && !isRecord(row.input.variables)) throw new Error('input.variables 应为对象');
  if (!row.input.query?.trim() && !Object.keys(row.input.variables ?? {}).length) throw new Error('请填写输入问题或输入变量');
  if (row.input.metadataFilter != null && !isRecord(row.input.metadataFilter)) throw new Error('input.metadataFilter 应为对象');
  if (row.input.messages != null && (!Array.isArray(row.input.messages) || row.input.messages.some(m =>
    !['user','assistant'].includes(m?.role) || typeof m?.content !== 'string'))) throw new Error('历史消息应包含 role 和 content');
  const {turns} = row.input;
  if (turns !== undefined) {
    if (!Array.isArray(turns) || !turns.length || turns.length>8 || turns.some(t=>typeof t!=='string' || !t.trim())) {
      throw new Error('input.turns 需要 1 至 8 条非空的先行问题');
    }
    if (!row.input.query?.trim()) throw new Error('多轮用例需在 input.query 填写最后一轮问题');
  }
  const {retrieval, app} = row.expected ?? {};
  if (retrieval && !['ANSWERABLE','UNANSWERABLE','NOT_APPLICABLE'].includes(retrieval.mode)) throw new Error('请核对检索预期');
  const validateList = (values: unknown, key: string) => {
    if (values != null && (!Array.isArray(values) || values.some(v => typeof v !== 'string' || !v.trim()))) {
      throw new Error(key + ' 应为字符串数组');
    }
  };
  validateList(row.tags,'tags');
  validateList(retrieval?.evidenceIds,'evidenceIds');
  if (retrieval?.mode === 'ANSWERABLE' && !retrieval.evidenceIds?.length) throw new Error('有答案的用例需要至少一个证据 ID');
  if (retrieval?.mode !== 'ANSWERABLE' && retrieval?.evidenceIds?.length) throw new Error('无答案或不考检索时请移除证据');
  if (app != null && !isRecord(app)) throw new Error('expected.app 应为对象');
  if ((!retrieval || retrieval.mode === 'NOT_APPLICABLE') && !Object.keys(app ?? {}).length) throw new Error('请至少设置一种检索或应用预期');
  if (app) {
    if (app.priorTurns !== undefined) {
      if (!Array.isArray(app.priorTurns) || app.priorTurns.length!==turns?.length) throw new Error('priorTurns 应与先行问题数量一致');
      if (app.priorTurns.some(assertion=>!isRecord(assertion) || 'priorTurns' in assertion)) {
        throw new Error('每轮断言应为对象，不能嵌套 priorTurns');
      }
    }
    for (const key of ['referenceAnswer','answerEquals','status'] as const) {
      if (key in app && typeof app[key] !== 'string') throw new Error(key + ' 应为字符串');
    }
    for (const key of ['answerContains','answerExcludes','requiredNodeKeys','forbiddenNodeKeys','requiredTools','forbiddenTools'] as const) {
      validateList(app[key], key);
    }
    if (app.outputEquals != null && (!isRecord(app.outputEquals) || Object.keys(app.outputEquals).some(key=>!key.startsWith('/')))) {
      throw new Error('输出字段应使用 JSON Pointer 路径，如 /days');
    }
  }
  return row;
}

/** Accept JSONL, arrays and previous knowledge-hub payloads. Never trust supplied citations as observations. */
export function importCases(source: string, existing: string[] = []): EvalCase[] {
  const text = source.trim();
  if (!text) throw new Error('请粘贴用例或选择文件');
  let rows: unknown[];
  try {
    const data = JSON.parse(text);
    rows = Array.isArray(data) ? data : Array.isArray(data?.cases) ? data.cases : [data];
  } catch {
    rows = [];
    source.split(/\r?\n/).forEach((line,index) => {
      if (!line.trim()) return;
      try { rows.push(JSON.parse(line)); } catch { throw new Error('第 ' + (index + 1) + ' 行 JSON 格式错误'); }
    });
  }
  if (!rows.length) throw new Error('文件中没有可用的评测用例');
  const keys = [...existing];
  return rows.map((raw, i) => {
    try {
      if (!isRecord(raw)) throw new Error('用例应为 JSON 对象');
      const row = (!raw.input && 'query' in raw ? {
        caseKey: raw.id, input: {query:raw.query},
        expected: {retrieval: {mode:raw.noAnswerExpected === true ? 'UNANSWERABLE':'ANSWERABLE', evidenceIds:raw.relevantSegmentIds ?? []}},
      } : raw) as unknown as EvalCase;
      validateCase(row, keys);
      keys.push(row.caseKey);
      return row;
    } catch (e) {
      throw new Error('第 ' + (i + 1) + ' 条 · ' + messageOf(e));
    }
  });
}
export function download(name: string, data: string) {
  const file = URL.createObjectURL(new Blob([data], {type:'application/octet-stream'}));
  const anchor = document.createElement('a');
  anchor.href = file;
  anchor.download = name;
  anchor.click();
  setTimeout(()=>URL.revokeObjectURL(file),1000);
}
export async function readFile(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  if (file.size > 10 * 1024 * 1024) throw new Error('请将文件拆分为 10 MB 以内的小文件');
  return file.text();
}
export function requestId() {
  if (typeof globalThis.crypto.randomUUID === 'function') return crypto.randomUUID();
  // randomUUID isn't exposed on HTTP LAN hosts.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6]! & 15) | 64;
  bytes[8] = (bytes[8]! & 63) | 128;
  return Array.from(bytes, (n,i) => ([4,6,8,10].includes(i) ? '-' : '') + n.toString(16).padStart(2, '0')).join('');
}
