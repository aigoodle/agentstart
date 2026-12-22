<script setup lang="ts">
import { computed } from 'vue';
import WorkflowModelPicker from '@/workflow/WorkflowModelPicker.vue';
import ModelSource from '../ModelSource.vue';
import VideoDuration from '../VideoDuration.vue';
import PromptEditor from '@/components/PromptEditor.vue';
import WfField from '../WfField.vue';
import TaskCardSettings from './TaskCardSettings.vue';
import OutputItemCard from '../OutputItemCard.vue';
import nodeCardForm from '../utils/node_card_form';

defineProps<{ nodeId?: string }>();
const form: any = defineModel();
if (!form.value.modelSelector) form.value.model ??= {};
// Keep the saved VIDEO_GENERATION type editable while new nodes use plugin schemas.
if (!form.value.output?.length) form.value.output = structuredClone(nodeCardForm.VIDEO_GENERATION.output);
const outputState = computed(() => {
  const describe = (fields: any[]): any[] => fields.map(field => ({
    ...field, description: field.description || field.label,
    ...(field.children ? { children: describe(field.children) } : {}),
  }));
  return { structOutputEnabled: true, structOutput: { data: describe(form.value.output) } };
});
</script>

<template>
  <section class="video-config">
    <WfField title="视频模型（可选）">
      <ModelSource v-model="form" type="VIDEO">
        <WorkflowModelPicker v-model="form.model" model-type="VIDEO" :show-params="false" :auto-load-default="false" placeholder="选择视频模型，留空使用插件默认模型" />
        <button type="button" class="use-default" @click="form.model = {}">使用插件默认模型</button>
      </ModelSource>
    </WfField>
    <VideoDuration v-model="form" />
    <PromptEditor v-model="form.prompt" :node-id="nodeId || ''" title="提示词" :trigger-on-typing="false" />
    <p class="hint">生成参数使用模型管理中的配置。视频生成后，下游节点可使用视频地址。</p>
    <TaskCardSettings v-model="form.taskCard" kind="video" :narration="form.parameters?.narration ?? form.parameters?.nativeSpeech" :node-label="form.label" />
    <WfField title="输出变量" class="wf-output-field">
      <OutputItemCard :model-value="outputState" :show-title="false" readonly force-structured />
    </WfField>
  </section>
</template>

<style scoped>
.video-config { display: grid; gap: 12px; min-width: 0; max-width: 100%; overflow-wrap: anywhere; }
.video-config > * { min-width: 0; max-width: 100%; }
.use-default { border: 0; padding: 4px 0; color: var(--muted-foreground); background: transparent; font-size: 12px; cursor: pointer; }
.hint { margin: 0; color: var(--muted-foreground); font-size: 12px; line-height: 1.6; }
</style>
