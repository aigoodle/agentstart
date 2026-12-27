<script setup lang="ts">
import UiNotice from '../../../ui/components/InlineNotice.vue';
import { Select as ASelect, InputNumber as AInputNumber } from '../../../ui';

import { Button as AsShadcnButton } from '../../../ui/shadcn/button';
import { ShadcnSelect as AsShadcnSelect } from '../../../ui/components/ShadcnSelect';
import { Input as AsShadcnInput } from '../../../ui/shadcn/input';

import { computed, onMounted, ref, watch } from 'vue';

import { usePluginCatalog } from '../composables/usePluginCatalog';
import { defaultsOf, durationSeconds, pluginActionData } from '../utils/plugin_nodes';
import WfField from '../WfField.vue';
import TaskCardSettings from './TaskCardSettings.vue';
import OutputItemCard from '../OutputItemCard.vue';
import JsonSchemaForm from '../../../ui/components/JsonSchemaForm.vue';
import type { ConnectorConnection, ConnectorDefinition, ConnectorInstallation } from '../../../connector-hub/types';
import { parseJsonSchema } from '../../../connector-hub/types';
import { schemaOutputFields, parseSchemaUi, visibleSchemaFields } from '../../../connector-hub/schema-ui';
import VarInsertField from '@/workflow/VarInsertField.vue';
import VarSelectField from '@/workflow/VarSelectField.vue';
import PromptEditor from '@/components/PromptEditor.vue';
import ModelSource from '../ModelSource.vue';
import { modelTypeOf } from '../utils/invocation';
import VideoDuration from '../VideoDuration.vue';

defineProps<{ nodeId?: string }>();
const form: any = defineModel();
// Backward-compatible migration: configured legacy connectors remain plugin
// Actions; an empty/new connector opens directly in the message-send workflow.
form.value.connectorMode ??= form.value.connectorId ? 'CONNECTOR_ACTION' : 'CHANNEL_MESSAGE';
if (!form.value.workflowPlugin) {
  form.value.channelSource ??= 'REPLY_TRIGGER';
  if (form.value.channelSource === 'TRIGGER') form.value.channelSource = 'REPLY_TRIGGER';
  form.value.messageType ??= 'TEXT';
}
form.value.inputField ??= 'input';
form.value.inputText ??= '';
form.value.connectionSource ??= form.value.connectionId ? 'SELECTED' : 'DEFAULT';
const oldImageSources: Record<string, string> = {
  CURRENT_UPLOAD: 'current_upload_image', HISTORY_LATEST: 'history_image',
  HISTORY_UPLOAD: 'history_upload_image', HISTORY_GENERATED: 'history_generated_image',
};
if (oldImageSources[form.value.imageReferenceSource]) {
  form.value.inputs ??= {};
  form.value.inputs.referenceImages = `{{#sys.${oldImageSources[form.value.imageReferenceSource]}#}}`;
}
delete form.value.imageReferenceSource;
form.value.outputKey = 'result';
form.value.installationId = null;
const connectorOutputChildren = [
  { type: 'boolean', name: 'success', value: true, label: '是否执行成功' },
  { type: 'object', name: 'data', value: {}, label: '业务返回数据' },
  { type: 'array', name: 'content', value: [], label: '文本或资源内容' },
  { type: 'object', name: 'metadata', value: {}, label: '执行元数据' },
  { type: 'string', name: 'provider', value: '', label: '连接器提供方' },
  { type: 'string', name: 'connectorId', value: '', label: '连接器 ID' },
  { type: 'string', name: 'actionId', value: '', label: 'Action ID' },
  { type: 'string', name: 'connectionId', value: '', label: '连接账号 ID' },
  { type: 'string', name: 'messageId', value: '', label: '渠道消息 ID' },
  { type: 'string', name: 'channelId', value: '', label: '消息渠道 ID' },
  { type: 'string', name: 'targetId', value: '', label: '接收目标 ID' },
  { type: 'string', name: 'conversationId', value: '', label: '会话 ID' },
];
if (!Array.isArray(form.value.output)) form.value.output = [];
if (!form.value.output[0]) form.value.output[0] = { type: 'object', name: form.value.outputKey || 'result', value: {}, label: '连接器执行结果' };
const catalog = usePluginCatalog();
const { client } = catalog;
const connectors = ref<ConnectorDefinition[]>([]);
const installations = ref<ConnectorInstallation[]>([]);
const connections = ref<ConnectorConnection[]>([]);
const loading = ref(false);
const error = ref('');

const entry = computed(() => {
  const { workflowPlugin, connectorId, workflowNodeId, actionId } = form.value;
  if (!workflowPlugin) return;
  // 旧图没有入口 ID，只按保存的动作匹配，禁止自动换到其他动作。
  return catalog.entries.value.find(item => item.pluginId === connectorId
    && (workflowNodeId ? item.id === workflowNodeId : item.actions.some(action => action.id === actionId)));
});
const connector = computed(() => connectors.value.find(item =>
  item.key.provider === form.value.provider && item.key.connectorId === form.value.connectorId));
const action = computed(() => {
  const actions = form.value.workflowPlugin ? entry.value?.actions : connector.value?.actions;
  return actions?.find(item => item.id === form.value.actionId);
});
const actionSchema = computed(() => parseJsonSchema(action.value?.inputSchema));
const bindingType = computed(() => modelTypeOf({ type: 'CONNECTOR', data: form.value }));
const isImageGeneration = computed(() => form.value.provider === 'plugin'
  && form.value.connectorId === 'media.image' && form.value.actionId === 'generate');
const cardKind = computed(() => {
  const { provider, connectorId, actionId } = form.value;
  if (provider !== 'plugin') return;
  if (isImageGeneration.value) return 'image';
  if (connectorId === 'media.video' && actionId === 'generate') return 'video';
  if (connectorId === 'media.compose' && actionId === 'compose') return 'compose';
});
const speechHint = ref('');
const speechWarning = ref(false);
watch(() => {
  const inputs = form.value.inputs;
  const model = inputs?.model;
  if (cardKind.value !== 'video' || form.value.modelSelector) return;
  const mode = inputs?.parameters?.nativeSpeech ? 'nativeSpeech' : inputs?.parameters?.narration ? 'fixedVoice' : null;
  if (mode) return { mode, modelId: model?.modelId, modelName: model?.modelName,
    providerName: model?.providerName ?? model?.modelProvider };
}, async (selection, _, onCleanup) => {
  speechHint.value = '';
  speechWarning.value = false;
  if (!selection) return;
  const { mode, ...model } = selection;
  const smart = mode === 'nativeSpeech';
  const need = smart ? '人物首帧和同步人声' : '人物首帧和外部音轨';
  if (!model.modelId && !model.modelName) {
    speechHint.value = `请确认插件默认模型支持${need}。`;
    return;
  }
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  try {
    const response = await client.raw('/video-models/capabilities', {
      method: 'POST', body: JSON.stringify(model), signal: controller.signal,
    });
    const payload = await response.json();
    if (controller.signal.aborted) return;
    const caps = (payload.data ?? payload).digitalHuman;
    if (!caps) throw new Error();
    speechWarning.value = !caps[mode];
    speechHint.value = speechWarning.value
      ? `当前模型不支持此节点的配音方式，请切换到支持${need}的视频模型。`
      : `单段 ${caps.minSeconds}–${caps.maxSeconds} 秒。` + (smart
        ? '在提示词中描述语气、重音和停顿，台词由口播参数传入，请勿再要求使用外部音轨。'
        : '按输入音轨驱动口型，提示词只描述表情、动作与镜头，避免要求重新配音。');
  } catch {
    if (controller.signal.aborted) return;
    speechWarning.value = true;
    speechHint.value = `暂时无法核对模型能力，请确认已启用模型并支持${need}。`;
  }
}, { immediate: true });
const actionUi = computed(() => {
  const ui = parseSchemaUi(action.value?.metadata?.uiSchema);
  if (form.value.modelSelector && bindingType.value) {
    return { ...ui, fields: { ...ui.fields, model: { widget: 'hidden' as const },
      ...(isImageGeneration.value ? { timeoutSeconds: { widget: 'hidden' as const } } : {}) } };
  }
  return isImageGeneration.value
    ? { ...ui, fields: { ...ui.fields, timeoutSeconds: { widget: 'hidden' as const } } }
    : ui;
});
const pluginTimeoutSeconds = computed({
  get() {
    if (isImageGeneration.value) return Number(form.value.inputs?.timeoutSeconds ?? 150);
    if (Number(form.value.timeoutMillis) > 0) return Number(form.value.timeoutMillis) / 1000;
    return durationSeconds(action.value?.timeout) || 60;
  },
  set(value: number | undefined) {
    if (value == null || !Number.isFinite(value)) return;
    const seconds = Math.max(1, Math.min(600, Math.round(value)));
    if (isImageGeneration.value) {
      form.value.inputs = { ...form.value.inputs, timeoutSeconds: seconds };
      form.value.timeoutMillis = (seconds + 30) * 1000;
    } else form.value.timeoutMillis = seconds * 1000;
  },
});
const outputChildren = computed(() => {
  const schema = parseJsonSchema(action.value?.outputSchema);
  const names = form.value.connectorMode === 'CHANNEL_MESSAGE'
    ? ['success', 'connectionId', 'messageId', 'channelId', 'targetId', 'conversationId', 'provider', 'metadata']
    : ['success', 'data', 'content', 'metadata', 'provider', 'connectorId', 'actionId', 'connectionId'];
  return connectorOutputChildren.filter(field => names.includes(field.name))
    .map(field => field.name === 'data'
      ? { ...field, type: schema.type ?? 'object', children: schemaOutputFields(schema) }
      : field);
});
// Rendering a task card must not replace a saved output schema with an
// incomplete discovery response. Only a new action changes the binding.
watch([() => form.value.connectorMode, () => form.value.provider, () => form.value.connectorId, () => form.value.actionId], () => {
  if (form.value.workflowPlugin) return;
  delete form.value.modelSelector;
  form.value.output[0].children = outputChildren.value;
});
const hasActionFields = computed(() => Object.keys(actionSchema.value.properties ?? {}).length > 0);
const actionConnectors = computed(() => connectors.value.filter((item) =>
  !item.capabilities?.length || item.capabilities.includes('ACTION')));
const availableConnections = computed(() => {
  const ids = new Set(installations.value.filter(item => item.provider === form.value.provider
    && item.connectorId === form.value.connectorId && item.enabled).map(item => item.id));
  return connections.value.filter(item => ids.has(item.installationId));
});

// Reuse the same output-variable UI as LLM nodes. The plugin owns the schema,
// so display a readonly projection without changing the runtime result namespace.
const outputState = computed(() => {
  const describe = (fields: any[]): any[] => fields.map(field => ({
    ...field, description: field.description || field.label,
    ...(field.children ? { children: describe(field.children) } : {}),
  }));
  const [result, ...additional] = form.value.output;
  const hasSavedSchema = result.children?.some((field: any) => field.name === 'data' && field.children?.length);
  const children = !action.value?.outputSchema && form.value.connectorMode === 'CONNECTOR_ACTION' && hasSavedSchema
    ? result.children : outputChildren.value;
  return { structOutputEnabled: true, structOutput: { data: describe([{ ...result, children }, ...additional]) } };
});

function updateInputs(next: Record<string, unknown>) {
  if (!form.value.workflowPlugin || !actionUi.value.fields) {
    form.value.inputs = next;
    return;
  }
  // 只清理本次切换后不再显示的条件字段，保留隐藏的模型参数和旧图数据。
  const fields = (values: Record<string, unknown>) =>
    visibleSchemaFields(actionSchema.value, actionUi.value, values).map(([name]) => name);
  const visible = new Set(fields(next));
  const inputs = { ...next };
  for (const name of fields(form.value.inputs ?? {})) {
    if (!visible.has(name) && actionUi.value.fields?.[name]?.showIf) delete inputs[name];
  }
  form.value.inputs = inputs;
}

function selectFunction(actionId: string) {
  const node = entry.value;
  const next = node?.actions.find(item => item.id === actionId);
  if (!node || !next || actionId === form.value.actionId) return;
  // 切换功能只重建与动作绑定的字段，保留节点名称、位置和连接引用。
  for (const field of ['timeoutMillis', 'taskTimeoutSeconds', 'modelSelector', 'taskCard']) {
    delete form.value[field];
  }
  Object.assign(form.value, pluginActionData(node, next), {
    workflowNodeId: node.id, inputText: '', inputField: 'input',
  });
}

const connectionError = ref('');
watch(() => form.value.connectionSource, async (source, _, onCleanup) => {
  connectionError.value = '';
  if (source !== 'SELECTED') return;
  let active = true;
  onCleanup(() => { active = false; });
  try {
    const [installed, accounts] = await Promise.all([
      client.connectors.listInstallations(), client.connectors.listConnections(),
    ]);
    if (!active) return;
    installations.value = installed;
    connections.value = accounts;
    form.value.connectionName ||= availableConnections.value.find(item => item.id === form.value.connectionId)?.name ?? '';
  } catch {
    if (active) connectionError.value = '无法读取已配置连接，请检查连接权限。';
  }
}, { immediate: true });

async function load() {
  loading.value = true;
  error.value = '';
  try {
    if (form.value.workflowPlugin) await catalog.load();
    else connectors.value = await client.connectors.list();
    if (!action.value) return;
    form.value.connectorName ||= entry.value?.pluginName ?? connector.value?.name ?? '';
    form.value.actionName ||= action.value.name;
    if (!form.value.inputs || (!form.value.workflowPlugin && !Object.keys(form.value.inputs).length)) {
      form.value.inputs = { ...defaultsOf(actionSchema.value), ...entry.value?.defaults };
      if (form.value.modelSelector) delete form.value.inputs.model;
    }
  } catch (cause: any) {
    error.value = cause?.message ?? '加载连接器失败';
  } finally {
    loading.value = false;
  }
}

watch([() => form.value.provider, () => form.value.connectorId], () => {
  // Installation IDs belong to one tenant/plugin. Reselecting a plugin releases
  // the old binding so the server resolves it by the current tenant and key.
  form.value.installationId = null;
  form.value.connectionId = '';
  form.value.connectionSource = 'DEFAULT';
  if (!connector.value?.actions.some((item) => item.id === form.value.actionId)) {
    form.value.actionId = '';
    form.value.inputs = {};
  }
  form.value.inputs = defaultsOf(actionSchema.value);
  form.value.inputText = '';
  form.value.connectorName = connector.value?.name ?? '';
});
watch(() => form.value.actionId, (next, previous) => {
  if (form.value.workflowPlugin) return;
  form.value.actionName = action.value?.name ?? '';
  if (next !== previous) form.value.inputs = defaultsOf(actionSchema.value);
});
watch(() => form.value.connectionId, () => {
  form.value.connectionName = connections.value.find((item) => item.id === form.value.connectionId)?.name ?? '';
});
onMounted(load);
</script>

<template>
  <div class="cnc">
    <div v-if="loading">{{ form.workflowPlugin ? '加载节点配置…' : '加载连接器…' }}</div>
    <UiNotice type="error" v-if="error" class="error">{{ error }}</UiNotice>
    <section v-if="form.workflowPlugin" class="plugin-function">
      <h4>{{ entry?.title || form.label }}</h4>
      <UiNotice type="error" v-if="catalog.error.value">{{ catalog.error.value }}</UiNotice>
      <UiNotice type="error" v-else-if="!loading && !action">
        当前入口或功能不可用，已保留原配置。请核对插件版本或重新选择节点。
      </UiNotice>
      <div class="cnc-field" v-if="entry && (entry.actions.length > 1 || !action)">
        功能
        <AsShadcnSelect :model-value="form.actionId" @update:model-value="selectFunction" placeholder="请选择功能">
          <option v-for="item in entry.actions" :key="item.id" :value="item.id">{{ item.name }}</option>
        </AsShadcnSelect>
        <small>切换功能会重置输入参数与输出变量，请检查下游引用。</small>
      </div>
      <p v-if="action">{{ entry?.actions.length === 1 ? entry.description : action.description }}</p>
    </section>
    <section v-if="!form.workflowPlugin" class="connector-kind-section">
      <h4>连接器类型</h4>
      <div class="connector-kind-grid">
        <AsShadcnButton size="sm" variant="ghost" type="button" class="connector-kind-card" :class="{ active: form.connectorMode === 'CHANNEL_MESSAGE' }" @click="form.connectorMode = 'CHANNEL_MESSAGE'">
          <strong>消息连接器</strong><span>向 QQ Bot、企业微信等渠道发送消息</span>
        </AsShadcnButton>
        <AsShadcnButton size="sm" variant="ghost" type="button" class="connector-kind-card" :class="{ active: form.connectorMode === 'CONNECTOR_ACTION' }" @click="form.connectorMode = 'CONNECTOR_ACTION'">
          <strong>插件连接器</strong><span>调用邮件、日历或自定义插件 Action</span>
        </AsShadcnButton>
      </div>
      <p>{{ form.connectorMode === 'CHANNEL_MESSAGE' ? '消息接收由开始节点触发器负责；当前节点只负责发送。' : '插件能力和消息账号相互独立，参数由插件 Action Schema 决定。' }}</p>
    </section>
    <template v-if="form.connectorMode !== 'CHANNEL_MESSAGE'">
    <template v-if="!form.workflowPlugin">
    <div class="cnc-field">连接器
      <AsShadcnSelect v-model="form.connectorId" @change="form.provider = ($event.target as HTMLSelectElement).selectedOptions[0]?.dataset.provider || ''">
        <option value="">请选择</option>
        <option v-for="item in actionConnectors" :key="`${item.key.provider}:${item.key.connectorId}`" :value="item.key.connectorId" :data-provider="item.key.provider">
          {{ item.name }}（{{ item.key.provider }}）
        </option>
      </AsShadcnSelect>
      <small v-if="connector?.metadata?.kind === 'PLUGIN'">{{ connector.metadata.runtime === 'JAVA' ? 'Java 插件' : '独立服务插件' }} · {{ connector.version }}</small>
    </div>
    <div class="cnc-field">Action
      <AsShadcnSelect v-model="form.actionId" :disabled="!connector">
        <option value="">请选择</option>
        <option v-for="item in connector?.actions || []" :key="item.id" :value="item.id">{{ item.name }} · {{ item.riskLevel }}</option>
      </AsShadcnSelect>
    </div>
    </template>
    <component :is="form.workflowPlugin ? 'details' : 'div'" class="plugin-connection" :open="form.connectionSource !== 'DEFAULT'">
      <summary v-if="form.workflowPlugin">连接设置 · {{ form.connectionSource === 'DEFAULT' ? '默认配置' : '自定义' }}</summary>
      <UiNotice type="error" v-if="connectionError">{{ connectionError }}</UiNotice>
      <div class="cnc-field">连接配置来源
        <AsShadcnSelect v-model="form.connectionSource">
          <option value="DEFAULT">{{ action?.metadata?.useDefaultConnection ? '使用插件管理中的默认配置' : '使用运行时默认配置' }}</option>
          <option value="SELECTED">选择已配置连接</option>
          <option value="DYNAMIC">从上游参数动态确定</option>
        </AsShadcnSelect>
      </div>
      <div class="cnc-field" v-if="form.connectionSource === 'SELECTED'">已配置连接
        <AsShadcnSelect v-model="form.connectionId">
          <option value="">请选择</option>
          <option v-for="item in availableConnections" :key="item.id" :value="item.id">{{ item.name }} · {{ item.status }}</option>
        </AsShadcnSelect>
        <small>节点只保存连接 ID；后台会携带当前租户和用户上下文，凭证保持加密存储且不会进入工作流参数。</small>
      </div>
      <div class="cnc-field" v-if="form.connectionSource === 'DYNAMIC'">连接 ID
        <VarSelectField size="middle" v-model="form.connectionIdTemplate" :node-id="nodeId || ''" placeholder="选择一个上游 connectionId 参数" />
        <small>运行时解析连接 ID，适合同一个工作流由不同用户使用各自的连接账号。</small>
      </div>
    </component>
    <section v-if="form.provider === 'plugin' && form.actionId && (!form.workflowPlugin || action)" class="plugin-timeout-section">
      <WfField title="插件超时（秒）" inline>
        <a-input-number v-model:value="pluginTimeoutSeconds" :min="1" :max="600" :step="1"
          aria-label="插件超时（秒）" size="small" class="plugin-timeout-input" />
      </WfField>
      <small>{{ isImageGeneration ? '图片模型等待时间，默认 150 秒；节点额外预留 30 秒用于处理结果。' : '本次插件调用的最长执行时间，默认采用插件声明的时限。' }}可设置 1–600 秒。</small>
    </section>
    <section v-if="action">
      <h4>输入参数</h4>
      <p>配置本次执行的输入，点击“+变量”可引用上游节点的结果。</p>
      <ModelSource v-if="bindingType" v-model="form" :type="bindingType" connector />
      <VideoDuration v-if="cardKind === 'video'" v-model="form.inputs" />
      <JsonSchemaForm
        :key="action.id"
        :model-value="form.inputs"
        @update:model-value="updateInputs"
        :schema="action.inputSchema"
        :ui-schema="actionUi"
        :allow-advanced="false"
        empty-text="此 Action 未提供可渲染的输入字段，请由连接器提供方补充 inputSchema.properties。"
        :node-id="nodeId || ''"
        :conversation-images="form.provider === 'plugin' && form.connectorId === 'media.image' && form.actionId === 'generate'"
      />
      <template v-if="!hasActionFields">
        <div class="cnc-field generic-input-label">输入内容
          <VarInsertField size="middle" v-model="form.inputText" :node-id="nodeId || ''" placeholder="输入文本，或选择上游节点参数" />
          <small>适用于没有声明参数 Schema 的插件，使用方式与提示词一致。</small>
        </div>
        <div class="cnc-field input-field-label">传递字段名
          <AsShadcnInput v-model="form.inputField" placeholder="input"/>
          <small>默认传给插件的 <code>input</code> 字段；如果插件要求 query、content 或 message，请在这里填写。</small>
        </div>
        <small class="schema-diagnostic">Schema 来源：{{ form.provider }}/{{ form.connectorId }}/{{ action.id }}</small>
      </template>
    </section>
    <UiNotice type="warning" v-if="action?.riskLevel === 'DESTRUCTIVE'" class="warning">高风险操作：运行前请确认权限和目标对象。</UiNotice>
    <p v-if="speechHint" role="status" :class="speechWarning ? 'warning' : 'connector-tip'">{{ speechHint }}</p>
    <TaskCardSettings v-if="cardKind || form.taskCard" v-model="form.taskCard" :kind="cardKind"
      :narration="form.inputs?.parameters?.narration ?? form.inputs?.parameters?.nativeSpeech" :node-label="form.label" />
    </template>

    <template v-else>
      <section class="message-route-section">
        <h4>发送方式</h4>
        <div class="message-route-list">
          <AsShadcnButton size="sm" variant="ghost" type="button" class="message-route-card" :class="{ active: form.channelSource === 'REPLY_TRIGGER' }" @click="form.channelSource = 'REPLY_TRIGGER'">
            <span class="message-route-check">{{ form.channelSource === 'REPLY_TRIGGER' ? '✓' : '' }}</span>
            <span><strong>回复当前触发消息</strong><small>哪里来、回哪里；使用本次收到消息的机器人账号、会话和回复目标。</small></span>
          </AsShadcnButton>
          <AsShadcnButton size="sm" variant="ghost" type="button" class="message-route-card" :class="{ active: form.channelSource === 'DYNAMIC' }" @click="form.channelSource = 'DYNAMIC'">
            <span class="message-route-check">{{ form.channelSource === 'DYNAMIC' ? '✓' : '' }}</span>
            <span><strong>发送到其他消息渠道</strong><small>从上游参数取得连接器账号和接收目标，可发送到另一个机器人或渠道。</small></span>
          </AsShadcnButton>
        </div>
        <p v-if="form.channelSource === 'REPLY_TRIGGER'">运行时读取 triggers.connectionId、message.replyTargetId 和 message.conversationId。</p>
        <p v-else>不绑定设计者的个人账号；后台会按本次运行用户和租户重新校验权限。</p>
      </section>
      <div class="cnc-field" v-if="form.channelSource === 'DYNAMIC'">连接器账号 ID
        <VarSelectField size="middle" v-model="form.channelConnectionId" :node-id="nodeId || ''" placeholder="选择一个上游 connectionId 参数" />
        <small>工作流不保存个人账号；每次运行根据变量取得连接 ID，并由后台校验当前租户和用户是否有权使用。</small>
      </div>
      <div class="cnc-field" v-if="form.channelSource === 'DYNAMIC'">接收目标
        <VarInsertField size="middle" v-model="form.targetId" :node-id="nodeId || ''" placeholder="用户/群 ID，可选择上游参数" />
      </div>
      <div class="cnc-field" v-if="form.channelSource === 'DYNAMIC'">会话 ID（可选）
        <VarInsertField size="middle" v-model="form.channelConversationId" :node-id="nodeId || ''" placeholder="可选择上游 conversationId" />
      </div>
      <div class="cnc-field">消息类型
        <a-select v-model:value="form.messageType" :options="['TEXT','IMAGE','AUDIO','VIDEO','FILE'].map(value => ({ value, label: value }))" />
      </div>
      <section class="send-content-section">
        <PromptEditor v-model="form.messageContent" title="发送内容" :node-id="nodeId || ''" :trigger-on-typing="false" placeholder="输入要发送的消息，点击上方 +变量引用上游参数" min-height="110px" max-height="260px" />
        <small>可以组合固定文字与“开始 → message → content”、LLM 或 Agent 输出。</small>
      </section>
      <div class="connector-tip">需要同时发 QQ、通知另一个机器人或发送 Email 时，请在流程中添加多个连接器节点；Email 使用“插件连接器”中的发送邮件 Action。</div>
    </template>
    <div class="wf-config-section connector-output-section">
      <WfField class="wf-output-field" title="输出变量">
        <OutputItemCard :model-value="outputState" :show-title="false" readonly force-structured />
      </WfField>
    </div>
  </div>
</template>

<style scoped>
.cnc { display:grid; grid-template-columns:minmax(0,1fr); min-width:0; max-width:100%; gap:16px; container-type:inline-size; }
.cnc > *, .cnc section > *, .cnc .cnc-field > * { min-width:0; max-width:100%; box-sizing:border-box; }
.cnc :deep(button) { min-width:0; }
.cnc :deep(input), .cnc :deep(select), .cnc :deep(textarea) { width:100%; min-width:0; max-width:100%; box-sizing:border-box; }
.cnc :deep(.wf-vi) { min-width:0; max-width:100%; }
.cnc code, .cnc small, .cnc p { overflow-wrap:anywhere; }
.cnc .cnc-field { min-width:0; grid-template-columns:minmax(0,1fr); }

.cnc .cnc-field { display:grid; gap:6px; font-size:13px; }
.cnc .cnc-field small { color: var(--muted-foreground); font-size:11px; line-height:1.5; }

.cnc section { display:grid; grid-template-columns:minmax(0,1fr); min-width:0; gap:10px; }
.plugin-connection summary { cursor:pointer; font-size:12px; color:var(--muted-foreground); }
.plugin-connection .cnc-field + .cnc-field, .plugin-connection summary + .cnc-field { margin-top:10px; }
.cnc h4,.cnc p { margin:0; }
.cnc p { font-size:12px; color: var(--muted-foreground); line-height:1.5; }
.plugin-timeout-section { padding:12px 10px; border:1px solid var(--wf-config-border, var(--border)); border-radius:8px; background:var(--wf-config-surface); }
.plugin-timeout-section :deep(.wf-field-body) { margin-top:0; }
.plugin-timeout-section :deep(.plugin-timeout-input) { width:100px; text-align:right; }
.plugin-timeout-section small { font-size:11px; line-height:1.5; color:var(--muted-foreground); }
.schema-diagnostic { color: var(--muted-foreground); font:11px ui-monospace,monospace; }
.error { color: var(--wf-config-danger); }
.warning { padding:9px; background: var(--wf-config-warning-bg); color: var(--wf-config-warning); border-radius:6px; }
.cnc h4 { font-size: var(--wf-config-title-size, 14px); font-weight: 600; }
.connector-kind-grid { display:grid; grid-template-columns:minmax(0,1fr) minmax(0,1fr); gap:8px; }
.connector-kind-card { white-space:normal; min-width:0; display:grid; justify-content:stretch; gap:4px; height:auto; min-height:60px; padding:8px; text-align:left; color: var(--muted-foreground); background: var(--wf-config-surface, #fff); border: 1px solid var(--wf-config-border); border-radius:8px; cursor:pointer; }
.connector-kind-card strong { color: var(--foreground); font-size:13px; }
.connector-kind-card span { font-size:12px; line-height:1.45; }
.connector-kind-card:hover { border-color: var(--wf-config-accent-border); }
.connector-kind-card.active { border-color: var(--wf-config-accent); background: color-mix(in srgb, var(--wf-config-accent) 14%, var(--wf-config-surface, #fff)); box-shadow:0 0 0 2px color-mix(in srgb, var(--wf-config-accent) 10%, transparent); }
.connector-kind-card.active strong { color: var(--wf-config-accent-text); }
.message-route-section { display:grid; gap:9px; }
.message-route-list { display:grid; gap:8px; }
.message-route-card { height:auto; white-space:normal; display:grid; align-items:start; grid-template-columns:22px minmax(0,1fr); gap:8px; width:100%; padding:8px; text-align:left; color: var(--muted-foreground); background: var(--wf-config-surface, #fff); border: 1px solid var(--wf-config-border); border-radius:8px; cursor:pointer; }
.message-route-card:hover { border-color: var(--wf-config-accent-border); }
.message-route-card.active { border-color: var(--wf-config-accent); background: color-mix(in srgb, var(--wf-config-accent) 14%, var(--wf-config-surface, #fff)); }
.message-route-card strong,.message-route-card small { display:block; }
.message-route-card strong { margin-bottom:3px; color: var(--foreground); font-size:13px; }
.message-route-card small { color: var(--muted-foreground); font-size:12px; line-height:1.5; }
.message-route-check { display:grid; place-items:center; width:18px; height:18px; margin-top:1px; color: var(--muted-foreground); background: var(--muted); border-radius:50%; font-size:11px; }
.message-route-card.active .message-route-check { color: var(--primary-foreground); background: var(--wf-config-accent); }
.connector-tip { padding:9px 10px; color: var(--muted-foreground); background: var(--wf-config-surface-hover, #f9fafb); border-radius:7px; font-size:12px; line-height:1.55; }
.generic-input-label,.input-field-label { margin-top:4px; }
@container (max-width: 330px) { .connector-kind-grid { grid-template-columns:minmax(0,1fr); } }

.send-content-section > small { color: var(--muted-foreground); font-size:12px; line-height:1.5; }

</style>
