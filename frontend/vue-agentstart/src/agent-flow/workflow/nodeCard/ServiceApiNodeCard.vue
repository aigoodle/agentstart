<script setup lang="ts">
import { computed } from 'vue';

import WfField from '@/workflow/WfField.vue';

import ParamTableItem from '../ParamTableItem.vue';
import RequestFields from './RequestFields.vue';

defineProps<{
  /** 当前节点 id —— 变量插入面板需要，用于查询上游节点输出。 */
  nodeId?: string;
}>();

const formState: any = defineModel();

const nonEmptyCount = (rows: any) =>
  Array.isArray(rows) ? rows.filter((r) => r && r.name).length : 0;
const headerCount = computed(() => nonEmptyCount(formState.value.headers));
const paramCount = computed(() => nonEmptyCount(formState.value.parameters));
</script>

<template>
  <div class="wf-config-section">
    <WfField title="接口地址" required>
      <RequestFields v-model="formState" />
    </WfField>
  </div>

  <!-- 头部参数 -->
  <div class="wf-config-section">
    <WfField title="头部参数" foldable :default-fold="headerCount === 0">
      <template v-if="headerCount > 0" #operations>
        <span class="wf-http-badge">{{ headerCount }}</span>
      </template>
      <ParamTableItem v-model="formState.headers" name="headers" :node-id="nodeId" />
    </WfField>
  </div>

  <!-- 请求参数 -->
  <div class="wf-config-section">
    <WfField title="请求参数" foldable :default-fold="paramCount === 0">
      <template v-if="paramCount > 0" #operations>
        <span class="wf-http-badge">{{ paramCount }}</span>
      </template>
      <ParamTableItem
        v-model="formState.parameters"
        name="parameters"
        :node-id="nodeId"
      />
    </WfField>
  </div>
</template>

<style scoped>
.wf-http-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  padding: 0 6px;
  height: 18px;
  font-size: 10px;
  font-weight: 600;
  color: var(--wf-config-accent-text);
  background: color-mix(in srgb, var(--wf-config-accent) 14%, var(--wf-config-surface, #fff));
  border-radius: 9px;
  letter-spacing: 0.2px;
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
  text-transform: none;
}
</style>
