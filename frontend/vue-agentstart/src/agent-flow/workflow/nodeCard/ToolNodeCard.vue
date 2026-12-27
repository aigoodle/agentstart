<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { createAgentStartClient, type ToolCatalogItem } from '../../../client';
import { useAgentStartClient } from '../../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../../config';
import { parseJsonSchema, type JsonSchema } from '../../../connector-hub/types';
import JsonSchemaForm from '../../../ui/components/JsonSchemaForm.vue';
import WfField from '../WfField.vue';

defineProps<{ nodeId: string }>();
const form = defineModel<Record<string, any>>({ required: true });
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({
  baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers),
});
const tools = ref<ToolCatalogItem[]>([]);
const loading = ref(false);
const error = ref('');
const current = computed(() => tools.value.find(tool => tool.name === form.value.tool));
const schema = computed(() => parseJsonSchema(current.value?.inputSchema as string | JsonSchema | undefined));
async function load() {
  loading.value = true;
  error.value = '';
  try {
    tools.value = await client.tools.list();
  } catch {
    error.value = '读取工具目录失败，已保留原配置。';
  } finally {
    loading.value = false;
  }
}
onMounted(load);

// Never merge discovery metadata, credentials or UI defaults into the executable graph.
function choose(event: Event) {
  const tool = (event.target as HTMLSelectElement).value;
  if (tool && tool !== form.value.tool) {
    form.value.tool = tool;
    form.value.args = {};
  }
}
function changeOutput(event: Event) {
  const name = (event.target as HTMLInputElement).value.trim();
  const previous = form.value.outputKey ?? 'result';
  if (name === previous) return;
  form.value.outputKey = name;
  const fields: Record<string, any>[] = Array.isArray(form.value.output) ? form.value.output : [];
  const field = fields.find(item => item.name === previous);
  if (field) field.name = name;
  else form.value.output = [...fields, { name, type: 'string', label: '工具结果' }];
}
</script>

<template>
  <div class="wf-config-section tool-settings">
    <WfField title="工具" required>
      <div class="tool-line">
        <select aria-label="调用工具" :value="form.tool || ''" :disabled="loading" @change="choose">
          <option value="" disabled>{{ loading ? '加载中…' : '选择已注册的工具' }}</option>
          <option v-if="form.tool && !current" :value="form.tool">{{ form.tool }}</option>
          <option v-for="tool in tools" :key="tool.name" :value="tool.name" :disabled="tool.enabled === false">
            {{ tool.mcpServerId || tool.source || '本地' }} · {{ tool.name }}{{ tool.label && tool.label !== tool.name ? ' · ' + tool.label : '' }}
          </option>
        </select>
        <button type="button" :disabled="loading" @click="load">刷新</button>
      </div>
      <small v-if="error" role="alert">{{ error }}</small>
      <small v-else-if="!loading && form.tool && (!current || current.enabled === false)" role="alert">此工具未注册或未启用，请检查服务。</small>
      <small v-else-if="current?.description">{{ current.description }}</small>
      <small v-if="form.tool">更换工具会清空当前参数。运行时将直接调用所选工具。</small>
    </WfField>
    <WfField title="输入参数" v-if="form.tool">
      <small>文本参数可插入上游变量。嵌套对象和数组按固定 JSON 值传递。</small>
      <JsonSchemaForm :key="form.tool" v-model="form.args" :node-id="nodeId" :schema="schema" />
    </WfField>
    <WfField title="输出变量" required>
      <input aria-label="输出变量名" :value="form.outputKey ?? 'result'" @input="changeOutput" />
      <small>默认输出 result。修改名称后请同步更新下游引用。</small>
    </WfField>
  </div>
</template>

<style scoped>
.tool-line { display: flex; gap: 8px; align-items: center; }
.tool-settings input, .tool-settings select, .tool-settings button {
  font: inherit;
  color: var(--foreground);
  background: var(--background);
  border: 1px solid var(--border);
  border-radius: 6px;
  padding: 7px 9px;
  box-sizing: border-box;
}
.tool-settings input, .tool-settings select { min-width: 0; width: 100%; }
.tool-settings button { flex-shrink: 0; cursor: pointer; }
.tool-settings small { display: block; margin: 5px 0 9px; color: var(--muted-foreground); overflow-wrap: anywhere; }
.tool-settings small[role="alert"] { color: var(--destructive); }
</style>
