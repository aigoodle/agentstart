<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { Button } from '../../ui';
import { Modal } from '../../ui/components/Modal';
import JsonSchemaForm from '../../ui/components/JsonSchemaForm.vue';
import { createAgentStartClient, type ToolResultPresentation, type ToolCatalogItem } from '../../client';
import { useAgentStartClient } from '../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../config';
import { parseJsonSchema, type JsonSchema } from '../../connector-hub/types';
import { parseSchemaUi } from '../../connector-hub/schema-ui';

const props = defineProps<{ tool: ToolCatalogItem; nodeId?: string }>();
const emit = defineEmits<{ save: [parameters: Record<string, unknown>, presentation?: ToolResultPresentation]; close: [] }>();
const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value));
const parameters = ref<Record<string, unknown>>(clone(props.tool.presetParameters ?? {}));
const catalog = ref(props.tool);
const resultFormat = ref<ToolResultPresentation['format']>(props.tool.resultPresentation?.format ?? 'DEFAULT');
const resultInstructions = ref(props.tool.resultPresentation?.instructions ?? '');
const loading = ref(true);
const parameterForm = ref<InstanceType<typeof JsonSchemaForm>>();
const error = ref('');
const schema = computed(() => parseJsonSchema(catalog.value.inputSchema as string | JsonSchema | undefined));
const formSchema = computed(() => ({ ...schema.value, required: [] }));
const formUi = computed(() => {
  const ui = parseSchemaUi(catalog.value.uiSchema);
  // Keep every configurable input visible; unset conditional controls can still be supplied by the Agent.
  return { ...ui, fields: Object.fromEntries(Object.entries(ui.fields ?? {}).map(([name, field]) => {
    const { showIf, widget, ...rest } = field;
    return [name, { ...rest, ...(widget && widget !== 'hidden' ? { widget } : {}) }];
  })) };
});
function cleanedParameters(values: Record<string, unknown>) {
  return Object.fromEntries(Object.entries(values).filter(([, value]) => value !== undefined && value !== null && !(typeof value === 'string' && value.trim() === '')
    && !(typeof value === 'object' && Object.keys(value as object).length === 0)));
}
function updateParameters(values: Record<string, unknown>) { parameters.value = cleanedParameters(values); }
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({ baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers) });
onMounted(async () => {
  try {
    const current = (await client.tools.list()).find(tool => tool.name === props.tool.name);
    if (current) {
      catalog.value = { ...props.tool, ...current };
      // Older tool catalog snapshots omit action UI metadata; the connector remains authoritative.
      if (!catalog.value.uiSchema && current.provider && current.connectorId && current.actionId) {
        const connector = (await client.connectors.list()).find(item => item.key.provider === current.provider && item.key.connectorId === current.connectorId);
        catalog.value = { ...catalog.value, uiSchema: connector?.actions.find(action => action.id === current.actionId)?.metadata?.uiSchema };
      }
    }
    else error.value = '工具已不在目录中，请确认插件已启用。';
  } catch { error.value = '工具目录加载失败，当前显示已保存的参数定义。'; }
  finally { loading.value = false; }
});
function save() {
  if (parameterForm.value?.validate && !parameterForm.value.validate()) return;
  const instructions = resultInstructions.value.trim();
  const presentation = resultFormat.value === 'DEFAULT' && !instructions ? undefined : { format: resultFormat.value, instructions };
  emit('save', clone(cleanedParameters(parameters.value)), presentation);
}
</script>
<template>
  <Modal open centered title="工具参数" width="min(740px, calc(100vw - 32px))" @cancel="emit('close')">
    <div class="tool-parameter-config">
      <div class="tool-parameter-heading">
        <h3>{{ tool.label || tool.name }}</h3>
        <p>预设参数会提供给 Agent 作为参考，由 Agent 结合当前任务生成最终调用参数。</p>
      </div>
      <div class="parameter-reference-note">
        <strong>预设参考，按任务生成</strong>
        <p>可以填写提示词草稿、风格要求或常用参数。Agent 会综合预设与当前需求；未生成的字段使用预设值补齐。</p>
      </div>
      <p v-if="loading" role="status">正在加载参数定义…</p>
      <p v-if="error" role="alert" class="parameter-error">{{ error }}</p>
      <JsonSchemaForm ref="parameterForm" :model-value="parameters" :schema="formSchema" :ui-schema="formUi" :node-id="nodeId"
        layout="horizontal" preset-mode :allow-advanced="!Object.keys(schema.properties ?? {}).length"
        empty-text="这个工具没有需要预设的参数，Agent 会根据任务填写调用内容。"
        @update:model-value="updateParameters" />
      <section class="tool-result-config" aria-label="工具结果呈现">
        <h3>工具结果呈现</h3>
        <label for="tool-result-format">展示方式</label>
        <select id="tool-result-format" v-model="resultFormat">
          <option value="DEFAULT">由 Agent 自主组织</option>
          <option value="IMAGE_PREVIEW">图片预览（HTML 组件）</option>
        </select>
        <p>工具完成后，将展示要求随结果提供给 Agent，不作为插件调用参数。</p>
        <p v-if="resultFormat === 'IMAGE_PREVIEW'">使用 agent-image HTML 标签承载真实成果地址，由聊天端图片组件展示，支持放大查看和下载。</p>
        <label for="tool-result-instructions">结果补充提示词（可选）</label>
        <textarea id="tool-result-instructions" v-model="resultInstructions" rows="4" maxlength="8000"
          placeholder="例如：先展示生成的图片，再简要说明风格和尺寸；不要只返回查看链接。多张图片逐张展示。" />
        <p>用于指导 Agent 组织最终回复，不改变工具返回的数据和执行权限。</p>
      </section>
    </div>
    <template #footer>
      <div class="tool-parameter-footer">
        <Button type="text" @click="parameters = {}">清除预设</Button>
        <div><Button @click="emit('close')">取消</Button><Button type="primary" :disabled="loading" @click="save">保存参数</Button></div>
      </div>
    </template>
  </Modal>
</template>
<style scoped>
.tool-parameter-config { display: flex; flex-direction: column; gap: 22px; }
.tool-parameter-heading h3 { margin: 0 0 6px; font-size: 15px; font-weight: 600; color: var(--foreground); }
.tool-parameter-config p { margin: 0; font-size: 12px; color: var(--muted-foreground); line-height: 1.7; }
.parameter-reference-note { display: grid; gap: 4px; padding: 12px 14px; border-left: 2px solid var(--primary); background: var(--muted); border-radius: 0 6px 6px 0; }
.parameter-reference-note strong { font-size: 12px; font-weight: 500; color: var(--foreground); }
.tool-parameter-config :deep(.jsf-fields) { gap: 20px; }
.tool-parameter-config :deep(.jsf-horizontal .jsf-field) { grid-template-columns: 116px minmax(0, 1fr); align-items: start; }
.tool-parameter-config :deep(.jsf-label) { padding-top: 8px; }
.tool-parameter-config :deep(.jsf-field small) { line-height: 1.6; font-weight: 400; }
.tool-result-config { display: grid; gap: 10px; border-top: 1px solid var(--border); padding-top: 20px; }
.tool-result-config h3 { margin: 0 0 4px; font-size: 14px; }
.tool-result-config label { font-size: 12px; color: var(--foreground); }
.tool-result-config select, .tool-result-config textarea { width: 100%; padding: 9px 12px; color: var(--foreground); background: var(--background); border: 1px solid var(--border); border-radius: 6px; font: inherit; font-size: 12px; }
.tool-result-config textarea { resize: vertical; min-height: 96px; }
.tool-result-config select:focus-visible, .tool-result-config textarea:focus-visible { outline: 2px solid var(--primary); outline-offset: 2px; }
.tool-parameter-footer { display: flex; align-items: center; justify-content: space-between; width: 100%; gap: 16px; }
.tool-parameter-footer > div { display: flex; gap: 8px; }
.tool-parameter-config .parameter-error { color: var(--destructive); }
@media (max-width: 520px) {
  .tool-parameter-config :deep(.jsf-horizontal .jsf-field) { grid-template-columns: minmax(0, 1fr); }
  .tool-parameter-config :deep(.jsf-horizontal .jsf-field > :not(.jsf-label)) { grid-column: 1; }
  .tool-parameter-config :deep(.jsf-label) { padding-top: 0; }
}
</style>
