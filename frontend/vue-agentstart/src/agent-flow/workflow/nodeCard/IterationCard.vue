<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue';
import { Select } from '../../../ui';
import { useWorkflowStore } from '../../stores/workflow';
import WfField from '../WfField.vue';
import OutputItemCard from '../OutputItemCard.vue';
import { arrayVariableOptions, iterationOutputSchema } from '../utils/iteration';

const props = withDefaults(defineProps<{ nodeId?: string }>(), { nodeId: '' });
const formState = defineModel<any>({ required: true });
const store = useWorkflowStore();
const options = computed(() => arrayVariableOptions(store.getParentNodeList(props.nodeId)));
const selected = computed(() => {
  const selector = formState.value.iteratorVariableSelector;
  const path = Array.isArray(selector) && selector.length ? selector.join('.') : formState.value.inputList;
  return options.value.find(option => option.selector.join('.') === path);
});
const selectedValue = computed(() => selected.value?.value);
const inputWarning = computed(() => {
  const configured = formState.value.inputList || formState.value.iteratorVariableSelector?.length;
  return configured && !selected.value ? '已选变量已不可用或不是数组，请重新选择。' : '';
});
function selectInput(value: string) {
  const option = options.value.find(option => option.value === value);
  formState.value.iteratorVariableSelector = option?.selector ?? [];
  formState.value.inputList = option?.selector.join('.') ?? '';
}
// With a single eligible upstream array the intended list is unambiguous.
const mounted = ref(false);
let readyTimer: ReturnType<typeof setTimeout>;
onMounted(() => { readyTimer = setTimeout(() => { mounted.value = true; }, 0); });
onBeforeUnmount(() => clearTimeout(readyTimer));
watch([options, mounted], ([choices, ready]) => {
  if (ready && !formState.value.inputList && !formState.value.iteratorVariableSelector?.length && choices.length === 1) {
    selectInput(choices[0].value);
  }
}, { immediate: true });
const endFields = computed<any[]>(() => {
  const fields = (formState.value.subGraph?.nodes ?? [])
    .filter((node: any) => node.type === 'END').flatMap((node: any) => node.data?.output ?? []);
  return [...new Map(fields.filter((field: any) => field.name).map((field: any) => [field.name, field])).values()];
});
const outputOptions = computed(() => [
  { value: '', label: '结束节点的全部输出（对象）' },
  ...endFields.value.map(field => ({ value: field.name, label: `${field.name} · ${field.type || 'unknown'}` })),
]);
watch([endFields, () => formState.value.outputField, mounted], ([, field, ready]) => {
  if (!ready) return;
  const collected = iterationOutputSchema(formState.value.subGraph, field);
  const output = { name: formState.value.outputKey || 'result', type: 'array', label: '迭代结果',
    itemsType: collected?.type || 'object', children: collected?.children || [], value: [] };
  if (JSON.stringify(formState.value.output) !== JSON.stringify([output])) formState.value.output = [output];
}, { immediate: true });
const errorMode = computed({
  get: () => formState.value.errorMode || (formState.value.continueOnError ? 'continue' : 'terminate'),
  set: value => {
    formState.value.errorMode = value;
    formState.value.continueOnError = value === 'continue';
  },
});
const nodeCount = computed(() => formState.value.subGraph?.nodes?.filter((node: any) => !['START', 'END'].includes(node.type)).length ?? 0);
</script>

<template>
  <div class="wf-config-section">
    <p class="iteration-intro">此节点保留用于兼容已有流程。新流程请在 If/Else 中开启「遍历数组」。</p>
    <WfField title="迭代数组" required>
      <template #tooltip>支持 LLM 的数组结构化输出，以及对象中的数组字段。对象本身不能直接迭代。</template>
      <Select :value="selectedValue" :options="options" style="width: 100%" allow-clear
        placeholder="选择上游数组变量" aria-label="迭代数组" @update:value="selectInput" />
      <p v-if="inputWarning" class="iteration-warning" role="alert">{{ inputWarning }}</p>
      <p v-else-if="!options.length" class="iteration-hint">请先连接上游节点，并将其输出设为数组，或定义一个数组字段。</p>
    </WfField>
  </div>

  <div class="wf-config-section">
    <WfField title="旧版迭代配置">
      <div class="iteration-context">
        <div><code>{{ formState.itemKey || 'item' }}</code><span>当前项</span><b>{{ selected?.schema?.itemsType || 'object' }}</b></div>
        <div><code>{{ formState.indexKey || 'index' }}</code><span>索引，从 0 开始</span><b>number</b></div>
      </div>
      <p class="iteration-hint">画布中已配置 {{ nodeCount }} 个处理节点。直接在循环区域添加 If/Else、LLM 等节点，条件和提示词均可引用当前项。</p>
    </WfField>
    <WfField title="每轮收集" is-subtitle>
      <Select v-model:value="formState.outputField" :options="outputOptions" :disabled="!formState.subGraph"
        style="width: 100%" placeholder="选择结束节点的返回值" aria-label="每轮收集" />
      <p class="iteration-hint">在区域内的「本轮结果」节点定义返回值，按输入顺序汇总到 result 数组。</p>
    </WfField>
  </div>

  <div class="wf-config-section">
    <WfField title="执行方式" is-subtitle><p class="iteration-hint">串行执行，按输入顺序依次处理。</p></WfField>
    <WfField title="错误处理" is-subtitle>
      <Select v-model:value="errorMode" :options="[
        { value: 'terminate', label: '终止工作流' },
        { value: 'continue', label: '保留 null 并继续下一项' },
      ]" style="width: 100%" />
      <p v-if="errorMode === 'default'" class="iteration-warning">原配置的默认值模式尚未支持，请重新选择错误处理方式。</p>
    </WfField>
  </div>
  <div class="wf-config-section"><WfField title="输出变量"><OutputItemCard v-model="formState" readonly :show-title="false" /></WfField></div>
</template>

<style scoped>
.iteration-intro, .iteration-hint { color: var(--muted-foreground); font-size: 12px; line-height: 1.7; margin: 6px 0; }
.iteration-intro { margin: 0 0 12px; }
.iteration-warning { color: var(--as-error, #dc2626); font-size: 12px; margin: 6px 0; }
.iteration-context { border: 1px solid var(--border); border-radius: 6px; padding: 6px 10px; }
.iteration-context > div { display: flex; gap: 10px; align-items: center; min-height: 30px; font-size: 12px; }
.iteration-context code { color: var(--foreground); min-width: 42px; }
.iteration-context span { flex: 1; color: var(--muted-foreground); }
.iteration-context b { color: var(--muted-foreground); font-weight: 400; font-size: 11px; }
</style>
