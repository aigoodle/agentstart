<script setup lang="ts">
import { Tag as ATag, Switch as ASwitch } from '../../../ui';

import PromptEditor from '@/components/PromptEditor.vue';
import WfField from '@/workflow/WfField.vue';

defineProps({
  attrListGroup: {
    type: Array,
    default: () => [],
  },
  /** 当前节点 id —— 变量插入面板需要，由 NodeConfigCard 从 selectNode.id 传下来。 */
  nodeId: {
    type: String,
    default: '',
  },
});

const formState: any = defineModel();
</script>

<template>
  <PromptEditor
    class="wf-config-prompt"
    title="ANSWER"
    :node-id="nodeId"
    v-model="formState.answer"
  />

  <div class="wf-config-section answer-memory-section">
    <WfField title="记录到记忆" inline>
      <template #tooltip>开启后，将本节点回复写入后续对话记忆。关闭后仍正常展示回复并保留执行日志。</template>
      <template #operations>
        <a-switch :checked="formState.recordToMemory !== false" @update:checked="formState.recordToMemory = $event" />
      </template>
    </WfField>
  </div>

  <div class="wf-config-section">
    <WfField title="输出" foldable default-fold>
      <template #tooltip>
        Answer 节点默认输出 <code>text</code> 字段，供下游节点引用。
      </template>
      <div class="answer-output">
        <span class="answer-output-name">text</span>
        <a-tag>string</a-tag>
        <span class="answer-output-desc">回复文本</span>
      </div>
    </WfField>
  </div>
</template>

<style scoped>
.answer-memory-section :deep(.wf-field-header) {
  min-height: 24px;
}

.answer-output {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  background: var(--wf-config-surface-hover, #f9fafb);
  border: 1px solid var(--border);
  border-radius: 6px;
}

.answer-output-name {
  font-size: 12px;
  font-weight: 500;
  color: var(--foreground);
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
}

.answer-output-desc {
  margin-left: auto;
  font-size: 11px;
  color: var(--muted-foreground);
}
</style>
