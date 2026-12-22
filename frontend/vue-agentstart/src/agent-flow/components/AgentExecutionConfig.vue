<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { Input, InputNumber, Select, Slider, Switch } from '../../ui';
import { createAgentStartClient } from '../../client';
import type { AgentRuntimeCapability } from '../../client/agents';
import { useAgentStartClient } from '../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../config';
import WfField from '../workflow/WfField.vue';
import { normalizeAgentStrategy } from './agent-configuration';

const model = defineModel<any>({ required: true });
watch(() => model.value, value => {
  value.runtimeType ??= 'AGENTSCOPE';
  value.strategy ??= normalizeAgentStrategy(value.agentStrategy);
  value.maxIterations ??= value.memory?.windows ?? 6;
  value.memoryEnabled ??= value.memory?.window?.enabled ?? true;
  value.memoryWindow ??= value.memory?.window?.size ?? 20;
  value.maxModelCalls ??= 0;
  value.maxToolCalls ??= 0;
  value.maxTotalTokens ??= 0;
}, { immediate: true });
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({ baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers) });
const runtimeTypes = ref<string[]>(['AGENTSCOPE', 'NATIVE']);
const error = ref('');
const runtimes = ref<AgentRuntimeCapability[]>([]);
const strategies = computed(() => {
  const supported = runtimes.value.find(item => item.type === model.value.runtimeType)?.strategies;
  return [
    { value: 'REACT', label: 'ReAct' }, { value: 'FUNCTION_CALLING', label: 'Function Calling' },
    { value: 'PLAN_EXECUTE', label: 'Plan Execute' },
  ].filter(item => !supported || supported.includes(item.value));
});
const runtimeOptions = computed(() => [...new Set([...runtimeTypes.value, model.value.runtimeType])].map(value => ({ value, label: value === 'NATIVE' ? '内置 Agent（兼容）' : value === 'AGENTSCOPE' ? 'AgentScope' : value })));
onMounted(async () => {
  try {
    runtimes.value = await client.agents.listRuntimes();
    runtimeTypes.value = runtimes.value.map(item => item.type);
  }
  catch { error.value = '无法加载运行方式，请确认后台已启动。'; }
});
</script>
<template>
  <div class="agent-execution-config">
    <WfField title="运行方式" required>
      <Select v-model:value="model.runtimeType" :options="runtimeOptions" />
      <small v-if="error" class="execution-error">{{ error }}</small>
    </WfField>
    <WfField v-if="!['NATIVE', 'AGENTSCOPE'].includes(model.runtimeType)" title="运行资源" required>
      <Input v-model:value="model.runtimeRef" placeholder="插件 ID/动作 ID，例如 acme.video/plan" />
    </WfField>
    <template v-else>
      <WfField title="Agent 策略" required>
        <Select v-model:value="model.strategy" :options="strategies" />
        <small v-if="model.runtimeType === 'AGENTSCOPE'">ReAct 和 Function Calling 共用工具调用循环。Plan Execute 增加规划步骤。</small>
      </WfField>
      <div class="execution-limits">
        <WfField title="总 Token 预算" hint="0 表示不限制；达到供应商报告的累计用量后停止后续模型请求，当前请求可能超出预算。"><InputNumber v-model:value="model.maxTotalTokens" :min="0" :precision="0" /></WfField>
        <WfField title="最大迭代次数"><InputNumber v-model:value="model.maxIterations" :min="1" :max="20" :precision="0" /></WfField>
        <WfField title="模型调用上限"><InputNumber v-model:value="model.maxModelCalls" :min="0" :precision="0" /></WfField>
        <WfField title="工具调用上限"><InputNumber v-model:value="model.maxToolCalls" :min="0" :precision="0" /></WfField>
      </div>
      <small>调用上限为 0 时不额外限制，检索仍受知识库查询额度约束。</small>
      <WfField title="对话记忆">
        <div class="execution-memory">
          <div class="execution-memory-toggle">
            <span>记忆窗口</span>
            <Switch v-model:checked="model.memoryEnabled" size="small" aria-label="启用对话记忆" />
          </div>
          <div class="execution-memory-slider">
            <Slider v-model:value="model.memoryWindow" :disabled="!model.memoryEnabled" :min="1" :max="100" style="flex: 1" />
            <InputNumber v-model:value="model.memoryWindow" :disabled="!model.memoryEnabled" :min="1" :max="100" :precision="0" size="small" style="width: 72px" />
          </div>
        </div>
      </WfField>
    </template>
  </div>
</template>
<style scoped>
.agent-execution-config { display: flex; flex-direction: column; gap: 12px; }
.agent-execution-config :deep(.wf-field + .wf-field) { margin-top: 0; }
.execution-limits { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.execution-memory { display: flex; flex-direction: column; gap: 8px; }
.execution-memory-toggle { display: flex; align-items: center; justify-content: space-between; }
.execution-memory-toggle span { font-size: 12px; color: var(--muted-foreground); }
.execution-memory-slider { display: flex; align-items: center; gap: 10px; }
.agent-execution-config small { font-size: 12px; color: var(--muted-foreground); }
.agent-execution-config .execution-error { color: var(--destructive); }
</style>
