<script setup lang="ts">
import { computed } from 'vue';
import {
  Input as AInput,
  InputNumber as AInputNumber,
  Select as ASelect,
  SelectOption as ASelectOption,
  Tooltip as ATooltip,
} from '../../../ui';

defineProps<{ showRetries?: boolean }>();
const formState = defineModel<{
  method: string;
  url: string;
  timeoutSeconds?: number;
  maxRetries?: number;
}>({ required: true });

const METHODS = ['GET', 'POST', 'PUT', 'DELETE', 'PATCH'] as const;

const methodStyle = computed(() => {
  const method = (formState.value.method || 'GET').toUpperCase();
  const colors: Record<string, string> = {
    GET: '#2563eb',
    POST: '#059669',
    PUT: '#d97706',
    DELETE: '#dc2626',
    PATCH: '#7c3aed',
  };
  return { '--http-method-color': colors[method] || '#6b7280' };
});
</script>

<template>
  <div class="wf-http-url" :style="methodStyle">
    <a-select
      v-model:value="formState.method"
      aria-label="请求方法"
      class="wf-http-method"
    >
      <a-select-option v-for="m in METHODS" :key="m" :value="m">
        {{ m }}
      </a-select-option>
    </a-select>
    <a-input
      v-model:value="formState.url"
      aria-label="请求地址"
      class="wf-http-url-input"
      placeholder="输入请求地址"
    />
  </div>
  <div class="wf-http-options">
    <a-tooltip title="请求超时（秒），1-600">
      <div class="wf-http-timeout">
        <span>超时</span>
        <a-input-number
          v-model:value="formState.timeoutSeconds"
          :min="1"
          :max="600"
          :step="1"
          aria-label="请求超时（秒）"
          size="small"
          placeholder="30"
          class="wf-http-timeout-input"
        />
        <span>秒</span>
      </div>
    </a-tooltip>
    <a-tooltip v-if="showRetries" title="失败重试次数（0-10）。仅在服务器无响应/超时时重试，返回错误码不重试。">
      <div class="wf-http-timeout">
        <span>重试</span>
        <a-input-number
          v-model:value="formState.maxRetries"
          :min="0"
          :max="10"
          :step="1"
          aria-label="重试次数"
          size="small"
          placeholder="0"
          class="wf-http-timeout-input"
        />
        <span>次</span>
      </div>
    </a-tooltip>
  </div>
</template>

<style scoped>
.wf-http-url {
  display: grid;
  grid-template-columns: 96px minmax(0, 1fr);
  gap: 8px;
}

.wf-http-url :deep(.wf-http-method) {
  font-size: 13px;
  font-weight: 600;
  color: color-mix(in srgb, var(--http-method-color) 60%, var(--foreground));
  background: color-mix(in srgb, var(--http-method-color) 8%, var(--background));
}

.wf-http-url-input {
  min-width: 0;
}

.wf-http-options,
.wf-http-timeout {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.wf-http-options {
  gap: 8px 20px;
  margin-top: 10px;
  font-size: var(--wf-config-label-size, 13px);
  color: var(--wf-config-text-secondary);
}

.wf-http-timeout-input {
  width: 64px;
  text-align: right;
}
</style>
