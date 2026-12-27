import type { ChunkingTemplate, ProcessRule } from './types';

export const templateNames: Record<ChunkingTemplate, string> = {
  STRUCTURE_AWARE: '结构感知',
  NAIVE: '通用分段',
  PARENT_CHILD: '父子分段',
  QA: '问答对',
  MARKDOWN: 'Markdown 标题',
  ONE: '整篇文档',
};

export function parseProcessRule(raw?: string): ProcessRule | undefined {
  if (!raw) return;
  try {
    const value = JSON.parse(raw);
    if (value && typeof value === 'object' && !Array.isArray(value)) return value;
  } catch {
    // Documents indexed before rule snapshots were available have no known rule.
  }
}

export function buildProcessRule(source: ProcessRule): ProcessRule {
  const parent = source.template === 'PARENT_CHILD';
  const rule = {
    template: 'NAIVE' as const,
    chunkTokens: parent ? 512 : 256,
    overlapTokens: parent ? 0 : 50,
    removeExtraWhitespace: true,
    removeUrlsEmails: false,
    protectStructuredBlocks: true,
    includeHeadingContext: true,
    parentMode: 'PARAGRAPH' as const,
    parentChunkTokens: 1024,
    ocrEnabled: false,
    ...source,
  };
  for (const key of ['separators', 'parentSeparators'] as const) {
    if (!rule[key]) continue;
    rule[key] = rule[key].filter(value => value.length > 0);
    if (!rule[key].length) delete rule[key];
  }
  return rule;
}

export function ruleError(rule: ProcessRule): string {
  if (!rule.template || !Object.hasOwn(templateNames, rule.template)) return '请选择受支持的分段方式。';
  if (rule.template === 'ONE') return '';
  const size = rule.chunkTokens ?? 0;
  const overlap = rule.overlapTokens ?? 0;
  if (!Number.isInteger(size) || size <= 0) return '分段长度应为正整数。';
  if (!Number.isInteger(overlap) || overlap < 0 || overlap >= size) return '重叠长度应为非负整数且小于分段长度。';
  if (rule.template === 'PARENT_CHILD' && rule.parentMode !== 'FULL_DOC' &&
      (!Number.isInteger(rule.parentChunkTokens) || (rule.parentChunkTokens ?? 0) <= 0)) {
    return '父块长度应为正整数。';
  }
  return '';
}
