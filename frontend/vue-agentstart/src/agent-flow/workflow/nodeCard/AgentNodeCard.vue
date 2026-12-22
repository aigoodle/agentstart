<script setup lang="ts">
import AgentCapabilities from '../../components/AgentCapabilities.vue';
import AgentKnowledgeConfig from '../../components/AgentKnowledgeConfig.vue';
import AgentExecutionConfig from '../../components/AgentExecutionConfig.vue';
import PromptEditor from '../../components/PromptEditor.vue';
import OutputItemCard from '../OutputItemCard.vue';
import WorkflowModelPicker from '../WorkflowModelPicker.vue';
import ModelSource from '../ModelSource.vue';
import WfField from '../WfField.vue';

import { computed, ref, watch } from 'vue';
import { InputNumber, Switch } from '../../../ui';
import AgentRouting from './AgentRouting.vue';
import { agentIssue, agentOutputs, type AppendAgent } from '../utils/agent';

defineProps<{ nodeId?: string }>();
const emit = defineEmits<{ appendAgent: [payload: AppendAgent] }>();
const formState = defineModel<any>({ required: true });
const mode = computed(() => formState.value.agentSource ?? 'INLINE');
const inline = computed(() => mode.value === 'INLINE');
const native = computed(() => inline.value && ['NATIVE', 'AGENTSCOPE'].includes(formState.value.runtimeType ?? 'AGENTSCOPE'));
watch(native, enabled => { if (!enabled) delete formState.value.modelSelector; });
const tools = computed<string[]>(() => Array.isArray(formState.value.tools) ? formState.value.tools
  .filter((t: any) => t && t.enabled !== false).map((t: any) => typeof t === 'string' ? t : t.name || t.toolName).filter(Boolean) : []);
const issue = computed(() => agentIssue(formState.value));
const outputState = computed(() => ({ output: agentOutputs(formState.value) }));
const schemaText = ref('');
watch(() => formState.value, form => {
  for (const key of ['systemPrompt', 'userPrompt']) {
    if (typeof form[key] === 'string') form[key] = { text: form[key] };
    form[key] ??= { text: key === 'userPrompt' ? '{{#sys.query#}}' : '' };
  }
  if (typeof form.model === 'string') form.model = { modelName: form.model };
  form.approvalRequiredTools ??= [];
  schemaText.value = typeof form.structOutput === 'string' ? form.structOutput : JSON.stringify(form.structOutput ?? { type: 'object', properties: {} }, null, 2);
}, { immediate: true });
const userInput = computed({
  get: () => formState.value.query ?? formState.value.userPrompt.text,
  set: (text: string) => {
    if (formState.value.query != null) formState.value.query = text;
    formState.value.userPrompt.text = text;
  },
});
function updateSchema() {
  try { formState.value.structOutput = JSON.parse(schemaText.value); }
  catch { formState.value.structOutput = schemaText.value; }
}
</script>
<template>
  <div class="wf-config-section">
    <AgentRouting v-model="formState" :allow-delegation="native" />
    <small v-if="issue" class="issue" role="alert">{{ issue }}</small>
  </div>
  <div v-if="inline" class="wf-config-section"><AgentExecutionConfig v-model="formState" /></div>
  <div v-if="native || (mode === 'AUTO' && formState.candidates?.length > 1)" class="wf-config-section">
    <WfField :title="native ? '模型' : '选择候选的模型'">
      <ModelSource v-if="native" v-model="formState" type="LLM">
        <WorkflowModelPicker v-model="formState.model" model-type="LLM" placeholder="使用默认模型" />
      </ModelSource>
      <WorkflowModelPicker v-else v-model="formState.model" model-type="LLM" placeholder="使用默认模型" />
    </WfField>
  </div>
  <div v-if="native" class="wf-config-section">
    <AgentCapabilities v-model="formState" :node-id="nodeId" tool-parameters />
    <WfField v-if="tools.length" title="执行前需要审批">
      <label v-for="name in tools" :key="name" class="tool">
        <input v-model="formState.approvalRequiredTools" type="checkbox" :value="name" />{{ name }}
      </label>
    </WfField>
    <small v-else>未选择工具时，Agent 无权调用注册工具。</small>
  </div>
  <div v-if="native" class="wf-config-section"><AgentKnowledgeConfig v-model="formState" :node-id="nodeId" /></div>
  <PromptEditor v-if="native" class="wf-config-prompt" title="SYSTEM" :node-id="nodeId" v-model="formState.systemPrompt.text" />
  <PromptEditor class="wf-config-prompt" title="USER" :node-id="nodeId" v-model="userInput" />
  <div class="wf-config-section">
    <WfField title="运行限制与输出" foldable default-fold>
      <div class="options">
        <label>执行超时（秒）<InputNumber v-model:value="formState.timeoutSeconds" :min="0" :precision="0" placeholder="继承流程" /></label>
        <template v-if="mode !== 'A2A'">
          <label>审批超时（秒）<InputNumber v-model:value="formState.approvalTimeoutSeconds" :min="0" :precision="0" placeholder="不限" /></label>
          <template v-if="!inline">
            <label>本地 Token 上限<InputNumber v-model:value="formState.maxTotalTokens" :min="0" :precision="0" placeholder="继承版本" /></label>
            <label>模型调用上限<InputNumber v-model:value="formState.maxModelCalls" :min="0" :precision="0" placeholder="继承版本" /></label>
            <label>工具调用上限<InputNumber v-model:value="formState.maxToolCalls" :min="0" :precision="0" placeholder="继承版本" /></label>
            <label>允许使用版本记忆<Switch :checked="formState.memoryEnabled !== false" @update:checked="v => formState.memoryEnabled = v" /></label>
          </template>
          <label v-if="formState.memoryEnabled !== false">循环各项共享对话记忆<Switch v-model:checked="formState.shareIterationMemory" /></label>
        </template>
        <label>校验结构化输出<Switch v-model:checked="formState.structOutputEnabled" @update:checked="updateSchema" /></label>
        <template v-if="formState.structOutputEnabled">
          <small>填写对象或数组的 JSON Schema。远程结果会在本地校验。</small>
          <textarea v-model="schemaText" rows="7" aria-label="JSON Schema" @input="updateSchema" />
        </template>
      </div>
    </WfField>
    <WfField class="wf-output-field" title="输出变量" foldable default-fold>
      <OutputItemCard :model-value="outputState" :show-title="false" readonly />
    </WfField>
  </div>
  <div v-if="nodeId" class="wf-config-section">
    <WfField title="下一位 Agent">
      <small>自动接收本节点的 text。若已连接结束或回复节点，将插入其前并转接直接引用的文本。</small>
      <div class="next">
        <button type="button" @click="emit('appendAgent', { source: nodeId, mode: 'PUBLISHED' })">＋ 指定 Agent</button>
        <button type="button" @click="emit('appendAgent', { source: nodeId, mode: 'AUTO' })">＋ 自动选择</button>
      </div>
    </WfField>
  </div>
</template>
<style scoped>
.next { margin-top: 8px; display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.next button, textarea { font-size: 13px; padding: 8px; color: inherit; border-radius: 6px; background: var(--background); border: 1px solid var(--border); }
.next button { cursor: pointer; color: var(--wf-accent, #7c3aed); }
.next button:hover { border-color: currentColor; }
.options { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; }
.options label, .tool { display: flex; justify-content: space-between; gap: 8px; align-items: center; font-size: 13px; }
.tool { justify-content: flex-start; overflow-wrap: anywhere; margin: 6px 0; }
small { display: block; color: var(--muted-foreground); font-size: 12px; line-height: 1.6; }
.issue { color: var(--destructive); margin-top: 8px; }
</style>
