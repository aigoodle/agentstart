<script setup lang="ts">
import { ref, watch } from 'vue';
import { ShadcnBoolean as Checkbox } from '../../ui/components/ShadcnBoolean';
import { ShadcnSelect as Select } from '../../ui/components/ShadcnSelect';
import { Input } from '../../ui/shadcn/input';
import { Textarea } from '../../ui/shadcn/textarea';
import { templateNames } from '../processRule';
import type { ChunkingTemplate, ProcessRule } from '../types';

const rule = defineModel<ProcessRule>({ required: true });
function setTemplate(template: ChunkingTemplate) {
  if (template === rule.value.template) return;
  rule.value = {
    ...rule.value, template,
    ...(template === 'PARENT_CHILD' ? { chunkTokens: 512, overlapTokens: 0 } : {}),
  };
}

// Keep the escaped draft while typing (including an unfinished trailing backslash).
function useSeparators(key: 'parentSeparators' | 'separators') {
  const separators = ref('');
  function decode(value: string) {
    return value.split('\n').map(line => line.replace(/\\([nrt\\])/g, (_, code: string) =>
      ({ n: '\n', r: '\r', t: '\t' })[code] ?? '\\'));
  }
  watch(() => rule.value[key], values => {
    if (JSON.stringify(values) !== JSON.stringify(decode(separators.value))) {
      separators.value = (values ?? []).map(value => value.replaceAll('\\', '\\\\')
        .replaceAll('\n', '\\n').replaceAll('\r', '\\r').replaceAll('\t', '\\t')).join('\n');
    }
  }, { immediate: true });
  function editSeparators(value: string | number) {
    separators.value = String(value);
    rule.value[key] = decode(separators.value);
  }
  return [separators, editSeparators] as const;
}
const [separators, editSeparators] = useSeparators('separators');
const [parentSeparators, editParentSeparators] = useSeparators('parentSeparators');
</script>

<template>
  <div class="kh-rule">
    <label>分段方式
      <Select :model-value="rule.template" aria-label="分段方式" @update:model-value="setTemplate">
        <option v-for="(label, key) in templateNames" :key="key" :value="key">{{ label }}</option>
      </Select>
    </label>
    <template v-if="rule.template === 'PARENT_CHILD'">
      <label>父块范围
        <Select v-model="rule.parentMode" aria-label="父块范围">
          <option value="PARAGRAPH">按段落</option><option value="FULL_DOC">整篇文档</option>
        </Select>
      </label>
      <label v-if="rule.parentMode !== 'FULL_DOC'">父块目标长度（Token）
        <Input v-model.number="rule.parentChunkTokens" type="number" min="1" aria-label="父块目标长度" />
      </label>
      <label v-if="rule.parentMode !== 'FULL_DOC'">父块分隔符
        <Textarea :model-value="parentSeparators" :rows="2" aria-label="父块分隔符" placeholder="留空沿用子块分隔符" @update:model-value="editParentSeparators" />
      </label>
    </template>
    <template v-if="rule.template !== 'ONE'">
      <div class="kh-lengths">
        <label>{{ rule.template === 'PARENT_CHILD' ? '子块' : '分段' }}长度（Token）
          <Input v-model.number="rule.chunkTokens" type="number" min="1" aria-label="分段长度" />
        </label>
        <label>重叠（Token）
          <Input v-model.number="rule.overlapTokens" type="number" min="0" aria-label="重叠长度" />
        </label>
      </div>
      <label>{{ rule.template === 'PARENT_CHILD' ? '子块分隔符' : '分隔符' }}
        <Textarea :model-value="separators" :rows="3" aria-label="分隔符" placeholder="留空使用系统默认分隔符" @update:model-value="editSeparators" />
        <small>按优先级每行一个。用 \n 表示换行，\t 表示制表符。</small>
      </label>
    </template>
    <template v-if="rule.template === 'STRUCTURE_AWARE'">
      <label class="kh-check"><Checkbox v-model="rule.protectStructuredBlocks" />保留表格和代码块边界</label>
      <label class="kh-check"><Checkbox v-model="rule.includeHeadingContext" />保留标题路径</label>
    </template>
    <label class="kh-check"><Checkbox v-model="rule.removeExtraWhitespace" />合并多余空白</label>
    <label class="kh-check"><Checkbox v-model="rule.removeUrlsEmails" />移除网址和邮箱地址</label>
    <label class="kh-check"><Checkbox v-model="rule.ocrEnabled" aria-label="对扫描页使用默认 OCR 插件（可能计费）" />对扫描页使用默认 OCR 插件（可能计费）</label>
    <small v-if="rule.ocrEnabled">预览只解析原始文字层，不调用 OCR。导入时需要可用的默认 OCR 连接。</small>
  </div>
</template>

<style scoped>
.kh-rule, .kh-rule label { display: grid; gap: 7px; min-width: 0; font-size: 13px; }
.kh-rule { gap: 14px; }
.kh-rule .kh-check { display: flex; align-items: center; gap: 8px; }
.kh-lengths { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.kh-rule small { color: var(--kh-color-text-secondary); line-height: 1.5; }
</style>
