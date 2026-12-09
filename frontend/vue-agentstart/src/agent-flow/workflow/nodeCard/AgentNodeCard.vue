<script setup lang="ts">
import AgentCapabilities from '../../components/AgentCapabilities.vue';
import AgentKnowledgeConfig from '../../components/AgentKnowledgeConfig.vue';
import AgentExecutionConfig from '../../components/AgentExecutionConfig.vue';
import PromptEditor from '../../components/PromptEditor.vue';
import OutputItemCard from '../OutputItemCard.vue';
import WorkflowModelPicker from '../WorkflowModelPicker.vue';
import WfField from '../WfField.vue';

defineProps<{ nodeId?: string }>();
const formState: any = defineModel();
const agentOutputState = { output: [
  { name: 'text', type: 'string', label: '生成内容' },
  { name: 'files', type: 'file', label: '生成文件' },
  { name: 'json', type: 'array', label: '生成 JSON' },
] };
</script>
<template>
  <div class="wf-config-section"><AgentExecutionConfig v-model="formState" /></div>
  <div v-if="['NATIVE', 'AGENTSCOPE'].includes(formState.runtimeType)" class="wf-config-section">
    <WfField title="模型" required><WorkflowModelPicker v-model="formState.model" model-type="LLM" placeholder="点击选择 Agent 模型" /></WfField>
  </div>
  <div v-if="['NATIVE', 'AGENTSCOPE'].includes(formState.runtimeType)" class="wf-config-section"><AgentCapabilities v-model="formState" :node-id="nodeId" tool-parameters /></div>
  <div v-if="['NATIVE', 'AGENTSCOPE'].includes(formState.runtimeType)" class="wf-config-section"><AgentKnowledgeConfig v-model="formState" :node-id="nodeId" /></div>
  <PromptEditor v-if="['NATIVE', 'AGENTSCOPE'].includes(formState.runtimeType)" class="wf-config-prompt" title="SYSTEM" :node-id="nodeId" v-model="formState.systemPrompt.text" />
  <PromptEditor class="wf-config-prompt" title="USER" :node-id="nodeId" v-model="formState.userPrompt.text" />
  <div class="wf-config-section">
    <WfField class="wf-output-field" title="输出变量" foldable default-fold><OutputItemCard :model-value="agentOutputState" :show-title="false" readonly /></WfField>
  </div>
</template>
