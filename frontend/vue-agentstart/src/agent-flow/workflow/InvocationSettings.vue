<script setup lang="ts">
import { computed, ref } from 'vue';
import { ArrowUp, ArrowDown, Plus, Trash2 } from '@lucide/vue';
import { Modal } from '../../ui';
import { Button } from '../../ui/shadcn/button';
import { Input } from '../../ui/shadcn/input';
import { ShadcnSelect as Select } from '../../ui/components/ShadcnSelect';
import { ShadcnBoolean as Toggle } from '../../ui/components/ShadcnBoolean';
import WorkflowModelPicker from './WorkflowModelPicker.vue';
import WorkflowDebugField from '../components/WorkflowDebugField.vue';
import {
  configured, fieldIssue, fieldOptions, inputReferences, startOf,
  type Control, type InvocationAction, type InvocationField, type ModelChoice, type StartInputs,
} from './utils/invocation';

const props = defineProps<{ agent?: boolean }>();
const emit = defineEmits<{ apply: [data: StartInputs, renames: Map<string, string>] }>();
const open = ref(false);
const enabled = ref(false);
const index = ref(0);
const fields = ref<InvocationField[]>([]);
const selected = computed(() => fields.value[index.value]);
const policy = ref<Record<string, ModelChoice[]>>({});
const models = computed(() => selected.value?.modelType ? policy.value[String(selected.value.id)] ?? [] : []);
const preview = ref<Record<string, unknown>>({});
const error = ref('');
const removing = ref(false);
let graph: any;
let originals = new Map<InvocationField, string>();
const current = computed<StartInputs>(() => ({
  variables: fields.value,
  invocation: { ...(props.agent ? graph?.invocation : startOf(graph)?.data?.invocation), version: 1, modelPolicies: policy.value },
}));
const active = computed(() => enabled.value ? fields.value.filter(v => v.ui?.exposed) : []);
const selectedOptions = computed(() => selected.value ? fieldOptions(current.value, selected.value) : []);
const references = computed(() => referenceMap.get(selected.value) ?? []);
let referenceMap = new Map<InvocationField, ReturnType<typeof inputReferences>>();
const controls = [
  { value: 'text', label: '文本' }, { value: 'number', label: '数字' }, { value: 'switch', label: '开关' },
  { value: 'select', label: '单选' }, { value: 'model', label: '模型' },
];
const primitiveTypes = ['string', 'number', 'boolean'];
const typeOptions = [...primitiveTypes, 'object', 'array', 'file'].map(value => ({ value, label: value }));
function kind(v: InvocationField): Control {
  return v.ui?.control ?? (v.options?.length ? 'select' : v.type === 'number' ? 'number' : v.type === 'boolean' ? 'switch' : 'text');
}
function choose(i: number) {
  index.value = i;
  removing.value = false;
  error.value = '';
}
function show(value: any, action?: InvocationAction, at?: number) {
  graph = value;
  const data: StartInputs = props.agent ? value : startOf(value)?.data ?? {};
  enabled.value = configured(data);
  policy.value = JSON.parse(JSON.stringify(data.invocation?.modelPolicies ?? {}));
  fields.value = JSON.parse(JSON.stringify(data.variables ?? []));
  originals = new Map(fields.value.map(v => [v, v.name]));
  referenceMap = new Map(fields.value.map(v => [v, inputReferences(graph, new Map([[v.name, v.name]]))]));
  const target = at == null ? undefined : fields.value[at];
  fields.value.sort((a, b) => (a.ui?.order ?? Number.MAX_SAFE_INTEGER) - (b.ui?.order ?? Number.MAX_SAFE_INTEGER));
  choose(target ? Math.max(0, fields.value.indexOf(target)) : 0);
  preview.value = {};
  if (action === 'add') add(!!props.agent);
  if (action === 'remove') removing.value = true;
  open.value = true;
}
defineExpose({ show });

function add(exposed = true) {
  fields.value.push({ name: '', label: '', type: 'string', required: false });
  choose(fields.value.length - 1);
  setExposure(exposed);
}
function ensureId(v: InvocationField) {
  if (!v.id) v.id = 'v_' + Array.from(crypto.getRandomValues(new Uint32Array(3)), n => n.toString(36)).join('');
  return String(v.id);
}
function setExposure(exposed: boolean) {
  const item = selected.value;
  ensureId(item);
  if (exposed) {
    enabled.value = true;
    item.type = item.type.toLowerCase();
    item.ui = { control: kind(item), placement: 'toolbar', ...item.ui, exposed };
    if (item.type === 'boolean' && typeof item.defaultValue === 'string') item.defaultValue = item.defaultValue === 'true';
    if (item.type === 'number' && typeof item.defaultValue === 'string' && item.defaultValue !== '') item.defaultValue = Number(item.defaultValue);
  } else if (item.ui) item.ui.exposed = false;
}
function changeControl(control: Control) {
  const v = selected.value;
  if (kind(v) === control) return;
  const type = control === 'select' && v.type === 'number' ? 'number'
    : control === 'switch' ? 'boolean' : control === 'number' ? 'number' : 'string';
  if (v.type !== type || ['select','model'].includes(control) || ['select','model'].includes(kind(v))) delete v.defaultValue;
  v.type = type;
  if (v.ui) v.ui.control = control;
  if (type !== 'number') { delete v.min; delete v.max; }
  if (control !== 'text') delete v.maxLength;
  if (control !== 'select') delete v.options;
  if (control === 'select') v.options ??= [];
  if (control === 'switch') v.defaultValue ??= false;
  if (control === 'model') {
    v.modelType ??= 'LLM';
    policy.value[ensureId(v)] ??= [];
  } else {
    delete v.modelType;
    delete policy.value[String(v.id)];
  }
}
function changeSelectType(type: string) {
  const v = selected.value;
  if (v.type === type) return;
  v.type = type;
  if (type !== 'number') { delete v.min; delete v.max; }
  v.options = [];
  delete v.defaultValue;
}
function addOption() {
  const v = selected.value;
  if (kind(v) === 'model') {
    const candidates = policy.value[ensureId(v)] ??= [];
    let n = candidates.length + 1;
    while (candidates.some(item => item.key === 'option_' + n)) n++;
    candidates.push({ key: 'option_' + n, label: '', ref: {} });
    if (candidates.length === 1 && !v.required) v.defaultValue = candidates[0].key;
  } else (v.options ??= []).push({ label: '', value: '' });
}
function renameChoice(item: ModelChoice, key: string) {
  const field = selected.value;
  if (field.defaultValue === item.key) field.defaultValue = key;
  if (preview.value[String(field.id)] === item.key) preview.value[String(field.id)] = key;
  item.key = key;
}
function removeField() {
  const [item] = fields.value.splice(index.value, 1);
  if (item.modelType) delete policy.value[String(item.id)];
  choose(Math.max(index.value - 1, 0));
}
function move(delta: number) {
  const target = index.value + delta;
  fields.value.splice(target, 0, ...fields.value.splice(index.value, 1));
  choose(target);
}
function save() {
  const renames = new Map<string, string>();
  for (const [i, field] of fields.value.entries()) {
    const previous = originals.get(field);
    if (previous && previous !== field.name) renames.set(previous, field.name);
    if (field.ui?.exposed) {
      if (props.agent && field.ui.control === 'model' && (field.modelType !== 'LLM' ||
        active.value.filter(v => v.ui?.control === 'model').length > 1)) {
        choose(i);
        error.value = '独立 Agent 仅支持开放一个语言模型参数。';
        return;
      }
      ensureId(field);
      if (!field.label?.trim()) field.label = field.name;
      field.ui.order = (i + 1) * 10;
      for (const k of ['min', 'max', 'maxLength', 'defaultValue'] as const) {
        if (field[k] === '') delete field[k];
      }
    }
    const issue = fieldIssue(current.value, field);
    if (issue) {
      choose(i);
      error.value = issue;
      return;
    }
  }
  const result = { ...current.value };
  if (!enabled.value) {
    if (fields.value.some(field => field.ui?.control === 'model')) {
      error.value = '切回原有控件前，请先将模型变量改为普通变量或移除。';
      return;
    }
    delete result.invocation;
    for (const field of fields.value) if (field.ui?.exposed) field.ui.exposed = false;
  }
  emit('apply', JSON.parse(JSON.stringify(result)), renames);
  open.value = false;
}
</script>

<template>
  <Modal v-model:open="open" title="调用参数" :width="1080" :mask-closable="false" :ok-text="agent ? '应用到设计器' : '应用到画布'" @ok="save">
    <div class="invocation" @keydown.stop>
      <div class="inv-head">
        <label class="inv-inline">
          <Toggle v-model="enabled" appearance="switch" aria-label="启用调用参数" />启用调用参数
        </label>
        <small>{{ enabled ? '发布后，用户可以在输入框中设置已开放的参数。' : '当前沿用应用原有的输入控件。' }}</small>
      </div>
      <div class="inv-grid">
        <section class="inv-list">
          <div class="inv-row">
            <strong>{{ agent ? '应用变量' : '开始节点变量' }}</strong>
            <Button variant="ghost" size="sm" aria-label="添加调用参数" @click="add()"><Plus :size="15" />添加</Button>
          </div>
          <button v-for="(v, i) in fields" :key="i" type="button" :aria-pressed="i === index" class="inv-item" @click="choose(i)">
            <span>{{ v.label || v.name || '新参数' }}</span>
            <small>{{ v.ui?.exposed ? '已开放' : '内部' }}</small>
            <small>{{ v.name }} · {{ v.modelType || v.type }}{{ v.defaultValue == null || v.defaultValue === '' ? '' : ' = ' + v.defaultValue }}</small>
            <small v-if="!agent && referenceMap.get(v)?.length">{{ referenceMap.get(v)?.length }} 处引用</small>
          </button>
          <p v-if="!fields.length">点击「添加」配置第一个参数。</p>
        </section>
        <section v-if="selected" :key="index" class="inv-edit">
          <div class="inv-row">
            <label class="inv-inline">
              <Toggle :checked="!!selected.ui?.exposed" appearance="switch" aria-label="开放给用户"
                :disabled="!primitiveTypes.includes(selected.type?.toLowerCase())" @update:model-value="setExposure" />
              开放给用户
            </label>
            <div class="inv-inline">
              <Button variant="ghost" size="icon-sm" aria-label="上移" :disabled="index === 0" @click="move(-1)"><ArrowUp /></Button>
              <Button variant="ghost" size="icon-sm" aria-label="下移" :disabled="index === fields.length - 1" @click="move(1)"><ArrowDown /></Button>
              <Button variant="ghost" size="icon-sm" aria-label="删除变量" @click="removing = true"><Trash2 /></Button>
            </div>
          </div>
          <div class="inv-pair">
            <label>变量名<Input v-model.trim="selected.name" aria-label="变量名" placeholder="duration" /></label>
            <label>显示名<Input v-model="selected.label" aria-label="显示名" placeholder="时长" /></label>
          </div>
          <label>说明<Input v-model="selected.description" aria-label="参数说明" placeholder="帮助用户了解参数的用途" /></label>
          <div v-if="selected.ui?.exposed" class="inv-pair">
            <label>控件<Select :model-value="kind(selected)" aria-label="控件" :options="controls" @update:model-value="changeControl" /></label>
            <label>展示位置<Select v-model="selected.ui.placement" aria-label="展示位置">
              <option value="toolbar">输入框底部</option><option value="more">更多参数</option>
            </Select></label>
          </div>
          <label v-else-if="!selected.ui?.control">变量类型<Select v-model="selected.type" :options="typeOptions" aria-label="变量类型" @update:model-value="delete selected.defaultValue" /></label>
          <label v-if="kind(selected) === 'select'">提交值类型
            <Select :model-value="selected.type" aria-label="提交值类型" @update:model-value="changeSelectType">
              <option value="string">文本</option><option value="number">数字</option>
            </Select>
          </label>
          <small v-if="agent && kind(selected) === 'model'">用户选择的语言模型将用于本轮 Agent 对话。每个 Agent 可开放一个模型参数。</small>
          <label v-else-if="kind(selected) === 'model'">模型类别
            <Select v-model="selected.modelType" aria-label="模型类别" @update:model-value="policy[String(selected.id)] = []; delete selected.defaultValue">
              <option value="LLM">语言模型</option><option value="VIDEO">视频模型</option><option value="IMAGE">图片模型</option>
              <option value="TTS">语音合成</option><option value="SPEECH2TEXT">语音识别</option>
            </Select>
          </label>
          <template v-if="['select', 'model'].includes(kind(selected))">
            <div class="inv-row">
              <strong>{{ kind(selected) === 'model' ? '允许使用的模型' : '候选项' }}</strong>
              <Button variant="ghost" size="sm" @click="addOption"><Plus :size="14" />添加选项</Button>
            </div>
            <div v-for="(item, i) in models" :key="i" class="inv-choice">
              <WorkflowModelPicker :model-value="item.ref" :auto-load-default="false" :show-params="false"
                :model-type="selected.modelType" :placeholder="item.ref.modelId || '选择模型'"
                @update:model-value="item.ref = { providerName: $event.providerName, modelName: $event.modelName }" />
              <div class="inv-line">
                <Input v-model.trim="item.label" placeholder="显示名，如 高清" :aria-label="'模型显示名 ' + (i+1)" />
                <Input :model-value="item.key" placeholder="选项键，如 quality" :aria-label="'模型选项键 ' + (i+1)"
                  @update:model-value="renameChoice(item, String($event).trim())" />
                <Button size="icon-sm" variant="ghost" :aria-label="'移除模型 ' + (i+1)" @click="models.splice(i, 1)"><Trash2 /></Button>
              </div>
            </div>
            <div v-for="(item, i) in selected.options" :key="i" class="inv-line">
              <Input v-model.trim="item.label" placeholder="显示名，如 8 秒" :aria-label="'选项名称 ' + (i+1)" />
              <Input v-if="selected.type === 'number'" v-model.number="item.value" type="number" placeholder="数字" :aria-label="'选项值 ' + (i+1)" />
              <Input v-else v-model="item.value" placeholder="提交值" :aria-label="'选项值 ' + (i+1)" />
              <Button size="icon-sm" variant="ghost" :aria-label="'移除选项 ' + (i+1)" @click="selected.options?.splice(i, 1)"><Trash2 /></Button>
            </div>
          </template>
          <div v-if="selected.type === 'number' && selected.ui?.exposed" class="inv-pair">
            <label>最小值<Input v-model.number="selected.min" type="number" aria-label="最小值" /></label>
            <label>最大值<Input v-model.number="selected.max" type="number" aria-label="最大值" /></label>
          </div>
          <label v-if="kind(selected) === 'text' && selected.ui?.exposed">最大长度<Input v-model.number="selected.maxLength" type="number" min="1" aria-label="最大长度" /></label>
          <div class="inv-pair">
            <label>默认值
              <Select v-if="['select', 'model'].includes(kind(selected))" v-model="selected.defaultValue" aria-label="默认值" :options="selectedOptions" allow-clear />
              <Input v-else-if="selected.type === 'number'" v-model.number="selected.defaultValue" aria-label="默认值" type="number" />
              <Select v-else-if="selected.type === 'boolean'" v-model="selected.defaultValue" aria-label="默认值" :options="[{label:'开启',value:true},{label:'关闭',value:false}]" allow-clear />
              <Input v-else v-model="selected.defaultValue" aria-label="默认值" />
            </label>
            <label class="inv-inline"><Toggle v-model="selected.required" aria-label="必填" />必填</label>
          </div>
          <small v-if="!agent">引用节点（{{ references.length }}）{{ references.map(r => r.node.data?.label || r.node.id).join('、') }}</small>
          <small v-if="agent && (removing || (originals.has(selected) && originals.get(selected) !== selected.name))">请核对提示词和开场白中的变量。</small>
          <small v-if="references.length && originals.get(selected) !== selected.name">变量引用会同步改名。请核对代码和自由文本中的引用。</small>
          <small v-if="!selected.ui?.exposed && references.length">请确认内部输入来源，已绑定的模型需重新设置。</small>
          <div v-if="removing" class="inv-row" role="alert">
            <span>{{ references.length ? '请先移除上方节点的引用。' : '确认删除此变量？' }}</span>
            <Button size="sm" variant="ghost" @click="removing = false">取消</Button>
            <Button v-if="!references.length" size="sm" variant="destructive" @click="removeField">确认删除</Button>
          </div>
        </section>
        <section v-else class="inv-edit">
          <strong>设置调用参数</strong><p>选择一个变量，设置用户能看到的控件和默认值。</p>
        </section>
        <section class="inv-preview">
          <strong>输入框预览</strong>
          <div class="inv-composer">
            <p>输入消息…</p>
            <template v-for="position in ['toolbar','more']" :key="position">
              <strong v-if="position === 'more' && active.some(v => v.ui?.placement === 'more')">更多参数</strong>
              <WorkflowDebugField v-for="v in active.filter(f => (f.ui?.placement ?? 'toolbar') === position)" :key="v.id"
                :item="{ ...v, options: fieldOptions(current, v) }" :model-value="preview[String(v.id)] ?? v.defaultValue"
                :path="v.name" @update:model-value="preview[String(v.id)] = $event" />
            </template>
            <small v-if="!active.length">{{ enabled ? '暂未开放参数' : '沿用原有输入控件' }}</small>
          </div>
          <small>预览中的选择不会改动默认值。</small>
        </section>
      </div>
      <div v-if="error" role="alert" class="inv-error">{{ error }}</div>
    </div>
  </Modal>
</template>

<style scoped>
.invocation { container-type: inline-size; font-size: 13px; color: var(--foreground); }
.invocation :is(section, label, .inv-choice, .inv-composer) { display: grid; min-width: 0; align-content: start; gap: 8px; }
.invocation :is(p,small) { margin: 0; font-size: 12px; color: var(--muted-foreground); overflow-wrap: anywhere; }
.invocation [role=alert] { color: var(--destructive); }
.inv-error { position: sticky; bottom: 0; padding: 8px; background: var(--background); border-top: 1px solid var(--border); }
.invocation :is(.inv-head, .inv-row, .inv-inline) { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.inv-row { justify-content: space-between; }
.inv-head { padding-bottom: 14px; border-bottom: 1px solid var(--border); }
.inv-grid { display: grid; grid-template-columns: minmax(180px, 1fr) minmax(300px, 2fr) minmax(210px, 1.2fr); }
.invocation section { padding: 16px; gap: 12px; max-height: min(63vh, 710px); overflow: auto; }
.invocation .inv-list { padding-left: 0; gap: 4px; }
.inv-edit { border-inline: 1px solid var(--border); }
.inv-item { display: grid; text-align: left; grid-template-columns: minmax(0, 1fr) auto; border: none; padding: 9px;
  background: transparent; color: inherit; cursor: pointer; gap: 4px; overflow-wrap: anywhere; border-radius: var(--radius); }
.inv-item small:nth-child(3) { overflow-wrap: anywhere; }
.inv-item[aria-pressed=true] { background: var(--accent); box-shadow: inset 3px 0 var(--primary); }
.inv-item:hover { background: var(--muted); }
.inv-item:focus-visible { outline: 2px solid var(--ring); }
.inv-pair, .inv-line { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.inv-line { grid-template-columns: minmax(0,1fr) minmax(0,1fr) auto; }
.inv-choice { padding-bottom: 10px; border-bottom: 1px solid var(--border); }
.inv-composer { padding: 12px; border: 1px solid var(--border); border-radius: var(--radius); }
.inv-composer p { padding-bottom: 16px; }
@container (max-width: 760px) {
  .inv-grid { grid-template-columns: 1fr; }
  .invocation section { max-height: none; border: none; padding: 12px 0; }
  .invocation .inv-list { max-height: 180px; }
}
</style>
