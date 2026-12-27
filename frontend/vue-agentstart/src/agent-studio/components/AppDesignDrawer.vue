<script setup lang="ts">
import AppGlyph from './AppGlyph.vue';
import { useMediaQuery } from '@vueuse/core';
import { Popover, PopoverTrigger, PopoverContent } from '../../ui/shadcn/popover';
import { Card as AsShadcnCard } from '../../ui/shadcn/card';

import { ShadcnBoolean as AsShadcnBoolean } from '../../ui/components/ShadcnBoolean';

import { Button as AsShadcnButton } from '../../ui/shadcn/button';
import { Textarea as AsShadcnTextarea } from '../../ui/shadcn/textarea';
import { Input as AsShadcnInput } from '../../ui/shadcn/input';

/**
 * AppDesignDrawer — Dify workspace-style full-screen design drawer.
 *
 * Layout parity with dify workspace / spring-agent-start's workspace/design:
 *
 *   ┌──────────────────────────────────────────────────────────────────────┐
 *   │  🤖 app-name                                       [ 保存 ][关闭×] │
 *   ├───────────────────┬──────────────────────────────────────────────────┤
 *   │ ┌─────────────┐   │                                                  │
 *   │ │ 🤖 App icon │   │   编排 pane                                       │
 *   │ │ app-name    │   │   ┌───────────────────┬──────────────────────┐   │
 *   │ │ description │   │   │  提示词           │  调试与预览           │   │
 *   │ │ 2024-01-15  │   │   │  变量 +添加       │  ─────                │   │
 *   │ │ v1.2 · 运行 │   │   │  知识库 +添加     │  聊天消息...           │   │
 *   │ └─────────────┘   │   │  工具 +添加       │  ─────                │   │
 *   │                   │   │  视觉 ⚪⚫         │  [ 和 Bot 聊天 ]      │   │
 *   │ ⚙ 编排            │   │                   │                      │   │
 *   │ 🔌 访问 API        │   └───────────────────┴──────────────────────┘   │
 *   │ 📋 日志与标注      │                                                  │
 *   │ 📈 监测           │   * For workflow / chatflow modes, the pane is    │
 *   │                   │     replaced by a full-width slot=designer.       │
 *   │  «« 折叠          │                                                  │
 *   └───────────────────┴──────────────────────────────────────────────────┘
 *
 * The drawer is UI-only — persistence + preview streaming go through the host
 * via the emitted `save` and `preview` events so the parent can call whatever
 * backend API it wants.
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';

import {
  ApiOutlined,
  AppstoreOutlined,
  BugOutlined,
  CloudUploadOutlined,
  CodeOutlined,
  CompassOutlined,
  CopyOutlined,
  DownloadOutlined,
  EditOutlined,
  AuditOutlined,
  EllipsisOutlined,
  FileTextOutlined,
  LineChartOutlined,
  PlayCircleOutlined,
  PlusOutlined,
  RocketOutlined,
  SaveOutlined,
  SafetyCertificateOutlined,
  ShopOutlined,
  SlidersOutlined,
} from '@ant-design/icons-vue';
import { configured, invocationIssues, modelFields, startOf, type StartInputs } from '../../agent-flow/workflow/utils/invocation';
import InvocationSettings from '../../agent-flow/workflow/InvocationSettings.vue';

import ChatIframePanel from '../../agent-flow/components/ChatIframePanel.vue';
import ChatflowExecutionTrace from '../../agent-flow/components/ChatflowExecutionTrace.vue';
import WorkflowDebugPanel from '../../agent-flow/components/WorkflowDebugPanel.vue';
import type {
  ChatDebugVariable,
  ChatIframeConfig,
} from '../../agent-flow/components/chat-iframe-types';
import AgentCapabilities from '../../agent-flow/components/AgentCapabilities.vue';
import AgentKnowledgeConfig from '../../agent-flow/components/AgentKnowledgeConfig.vue';
import AgentExecutionConfig from '../../agent-flow/components/AgentExecutionConfig.vue';
import { hydrateAgentCapabilities, serializeAgentCapabilities, type AgentCapabilitiesConfiguration } from '../../agent-flow/components/agent-configuration';
import type { AgentStrategy } from '../types';
import ModelPickerPopover from '../../model-provider-hub/components/ModelPickerPopover.vue';
import type { SelectedModel } from '../../model-provider-hub/types';
import { Drawer, message } from '../../ui';
import { useEvaluationLauncher } from '../../evaluation-hub/launch';

import type {
  AgentEntity,
  AgentVariable,
  StudioChatMessage,
  StudioKnowledge,
  StudioModelOption,
  StudioTool,
} from '../types';
import type { AppStudioApi } from '../api';
import type { AppMode } from '../adapters/types';
import DrawerFlowDesigner from '../panels/DrawerFlowDesigner.vue';
import LogAnnotationPanel from '../panels/LogAnnotationPanel.vue';
import MonitorPanel from '../panels/MonitorPanel.vue';
import AgentApiDocs, { type ApiEndpoint } from './AgentApiDocs.vue';
import AppPermissionsModal from './AppPermissionsModal.vue';
import type { AgentsNamespace } from '../../client/agents';
import VariableEditorModal from './VariableEditorModal.vue';

interface Props {
  open: boolean;
  /** The app row being edited — null while the drawer is closed. */
  app: AgentEntity | null;
  /**
   * Raw workflow-graph JSON for flow-mode apps. Provided by the host after it
   * has fetched the draft (Dify parity — the app row itself no longer carries
   * the graph). Leave empty for non-flow modes; the drawer only threads it
   * into the `#designer` slot.
   */
  initialGraphJson?: string;
  workflowHistory?: Array<{
    id: string;
    version?: string;
    markedName?: string;
    markedComment?: string;
    createdAt?: string;
  }>;
  /**
   * @deprecated Legacy dropdown data source — left in for backward compat, but
   * the top-right picker now uses {@link ModelPickerPopover}, which pulls the
   * enabled-model catalog itself via model-provider-hub. Only meaningful if you have
   * an existing caller passing a hand-curated model list.
   */
  models?: StudioModelOption[];
  tools?: StudioTool[];
  knowledgeBases?: StudioKnowledge[];
  /** Passed to the model-provider-hub picker for multi-tenant deployments. */
  tenantId?: string;
  /**
   * Callback bag for the drawer's built-in panels (日志/标注/监测). Every
   * method is optional — a panel whose backing call is missing degrades to
   * an empty-state placeholder rather than crashing. Consumers who want full
   * custom panels can still override via the {@code #logs} / {@code #monitor}
   * / {@code #designer} slots, in which case {@code api} is ignored.
   */
  api?: AppStudioApi;
  permissionsApi?: AgentsNamespace;
  /**
   * 聊天调试 iframe 配置。
   *   - 非 flow 模式（agent / chat / completion）：右侧「调试与预览」列直接
   *     渲染 iframe，AgentDebugPanel 兜底不再使用；
   *   - flow 模式（workflow / chatflow）：透传给 FlowDesigner 的
   *     「发起调试」按钮，点击后弹右侧抽屉。
   * 不传 → 保留原有的简单 previewMessages 面板。
   */
  chatConfig?: ChatIframeConfig | null;
  /**
   * 宿主的代理前缀，只用于「访问 API」tab 里生成 curl 示例的 base URL；
   * 组件内部真正发请求走的是 :api 里的回调（AgentAppsPage 会把它拼上
   * /agent-start 命名空间）。默认 `/api`，最终展示成
   * `${window.location.origin}/api/agent-start/v1`。
   */
  apiBase?: string;
}

const evaluate = useEvaluationLauncher();
const props = withDefaults(defineProps<Props>(), {
  models: () => [],
  tools: () => [],
  knowledgeBases: () => [],
  workflowHistory: () => [],
  api: () => ({}),
  apiBase: '/api',
});

const emit = defineEmits<{
  (e: 'update:open', v: boolean): void;
  (e: 'permissions-saved'): void;
  (
    e: 'save',
    payload: {
      appId: string;
      mode: AppMode;
      graphJson?: string;
      userInputForm?: Record<string, unknown>;
      name?: string;
      instructions?: string;
      openingStatement?: string;
      /** Plain vendor model name (e.g. {@code qwen3.6-plus}). */
      modelName?: string;
      /** Provider key that owns {@link modelName} (e.g. {@code qwen}). */
      modelProvider?: string;
      /** Structured selection (kept for callers that want the full record). */
      modelSelection?: SelectedModel;
      runtimeType?: string;
      runtimeRef?: string;
      strategy?: AgentStrategy;
      maxIterations?: number;
      maxModelCalls?: number;
      maxToolCalls?: number;
      maxTotalTokens?: number;
      memoryEnabled?: boolean;
      memoryWindow?: number;
      agentMode?: Record<string, unknown>;
      toolNames?: string[];
      skillIds?: string[];
      datasetIds?: string[];
      /** Serialised RetrievalConfig — top-k / method / rerank. */
      retrievalConfigJson?: string;
    },
  ): void;
  (
    e: 'preview',
    payload: {
      appId: string;
      query: string;
      onChunk: (text: string) => void;
      onDone: () => void;
      onError: (msg: string) => void;
    },
  ): void;
  /**
   * Host receives the full draft and must await its save before publishing.
   */
  (
    e: 'publish',
    payload: NonNullable<ReturnType<typeof collectSavePayload>>,
  ): void;
  /** Restore one selected immutable snapshot into the mutable draft. */
  (e: 'restore', payload: { appId: string; snapshotId: string }): void;
  /** Open the app's runtime page in a new tab (Dify parity: "运行"). */
  (e: 'run', payload: { appId: string }): void;
  /** Show the embed-snippet dialog. */
  (e: 'embed', payload: { appId: string }): void;
  /** Open the app inside the Explore marketplace. */
  (e: 'openInExplore', payload: { appId: string }): void;
  /** Publish the app to the tenant's marketplace / plaza. */
  (e: 'publishToMarket', payload: { appId: string }): void;
  /**
   * Open the "编辑基本信息" surface — fired from the top-left brand popover.
   * The drawer only exposes the trigger; the host owns the actual edit modal.
   */
  (e: 'editInfo', payload: { appId: string }): void;
  /** Duplicate the app row — brand popover shortcut. */
  (e: 'duplicate', payload: { appId: string }): void;
  /** Export the app as a Dify-compatible DSL YAML. */
  (e: 'exportDsl', payload: { appId: string }): void;
}>();

// ---------------------------------------------------------------------------
// Nav state — Dify's 4 canonical sections for an app's design page.
// ---------------------------------------------------------------------------
type NavKey = 'api' | 'logs' | 'monitor' | 'orchestrate' | 'permissions';
const nav = ref<NavKey>('orchestrate');
const compactScreen = useMediaQuery('(max-width: 900px)');
const railCollapsed = ref<boolean>();
const collapsed = computed(() => railCollapsed.value ?? compactScreen.value);
const updatedAt = computed(() => {
  if (!props.app?.updatedAt) return '';
  const date = new Date(props.app.updatedAt);
  if (!Number.isFinite(date.getTime())) return '';
  return date.toLocaleString('zh-CN', {
    month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false,
  });
});

const isFlowMode = computed(
  () => props.app?.mode === 'workflow' || props.app?.mode === 'chatflow',
);
const isWorkflowMode = computed(() => props.app?.mode === 'workflow');
const modeLabel = computed(() => {
  const m = props.app?.mode ?? 'agent';
  if (m === 'chat') return 'CHAT';
  if (m === 'agent') return 'AGENT';
  if (m === 'workflow') return 'WORKFLOW';
  if (m === 'chatflow') return 'CHATFLOW';
  if (m === 'completion') return 'COMPLETION';
  return String(m).toUpperCase();
});

// ---------------------------------------------------------------------------
// Editable form (staged locally, only committed on 保存).
// ---------------------------------------------------------------------------
interface EditableForm extends AgentCapabilitiesConfiguration {
  name: string;
  instructions: string;
  openingStatement: string;
  /** Plain vendor model name (e.g. {@code qwen3.6-plus}). */
  modelName: string;
  /** Provider key that owns {@link modelName} (e.g. {@code qwen}). */
  modelProvider: string;
  modelSelection: SelectedModel;
  skillIds: string[];
  datasetIds: string[];
  /** Preserve unrelated retrieval options alongside the shared Agent RAG settings. */
  retrievalConfigJson: string;
  runtimeType: string;
  runtimeRef: string;
  strategy: AgentStrategy;
  maxIterations: number;
  maxModelCalls: number;
  maxToolCalls: number;
  maxTotalTokens: number;
  memoryEnabled: boolean;
  memoryWindow: number;
  graphJson: string;
  vision: boolean;
  metadataFilter: boolean;
}
const form = ref<EditableForm>(makeEmptyForm());

function makeEmptyForm(): EditableForm {
  return {
    name: '',
    instructions: '',
    openingStatement: '',
    modelName: '',
    modelProvider: '',
    modelSelection: {},
    ...hydrateAgentCapabilities({}),
    runtimeType: 'AGENTSCOPE', runtimeRef: '', strategy: 'REACT', maxIterations: 6,
    maxModelCalls: 0, maxToolCalls: 0, maxTotalTokens: 0, memoryEnabled: true, memoryWindow: 20,
    skillIds: [],
    datasetIds: [],
    retrievalConfigJson: '',
    graphJson: '',
    vision: false,
    metadataFilter: false,
  };
}

function onPickModel(sel: SelectedModel) {
  form.value.modelSelection = sel;
  form.value.modelName = sel.modelName ?? '';
  form.value.modelProvider = sel.providerName ?? sel.provider ?? '';
}

/**
 * Rebuild the popover's structured selection from the two flat columns the
 * backend carries. LLM is the only type the app-level picker supports, so we
 * default {@code modelType} rather than round-tripping it.
 * <p>
 * Also folds the persisted {@code modelSettingsJson} — {temperature, topP,
 * maxTokens, thinkingMode, enable_thinking, …} — back onto
 * {@code completionParams} so the picker's parameter panel opens with the
 * values the user last saved, not the vendor defaults.
 */
function hydrateSelection(app: AgentEntity): SelectedModel {
  if (!app.modelName || !app.modelProvider) return {};
  const sel: SelectedModel = {
    providerName: app.modelProvider,
    modelName: app.modelName,
    modelType: 'LLM',
  };
  if (app.modelSettingsJson) {
    try {
      const parsed = JSON.parse(app.modelSettingsJson);
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        sel.completionParams = parsed as Record<
          string,
          boolean | number | string
        >;
      }
    } catch {
      // Ignore malformed JSON — picker will fall back to defaults.
    }
  }
  return sel;
}

const previewMessages = ref<StudioChatMessage[]>([]);
const previewInput = ref('');
const variables = ref<AgentVariable[]>([]);
const agentInputs = ref<StartInputs & Record<string, unknown>>();
const agentEditor = ref<InstanceType<typeof InvocationSettings>>();
const agentModel = computed(() => modelFields(agentInputs.value, 'LLM')[0]);
const agentConfigError = ref(false);
const agentDirty = ref(false);

function loadAgentInputs(app: AgentEntity) {
  agentInputs.value = undefined;
  agentConfigError.value = false;
  agentDirty.value = false;
  variables.value = [];
  if (app.mode !== 'agent' || !app.userInputFormJson) return;
  try {
    const input = JSON.parse(app.userInputFormJson);
    if (input == null || (Array.isArray(input) && !input.length)) return;
    if (typeof input !== 'object' || Array.isArray(input) ||
      (input.variables && !Array.isArray(input.variables))) throw new Error();
    agentInputs.value = input;
    variables.value = input.variables ?? [];
  } catch { agentConfigError.value = true; }
}

function openAgentInputs(action?: 'add' | 'edit' | 'remove', index?: number) {
  if (agentConfigError.value) return message.error('应用参数格式无法识别，已保留原配置。');
  agentEditor.value?.show(agentInputs.value ?? {}, action, index);
}

function applyAgentInputs(next: StartInputs, renames: Map<string, string>) {
  const updated = { ...agentInputs.value, ...next };
  if (!next.invocation) delete updated.invocation;
  agentInputs.value = updated;
  variables.value = (next.variables ?? []) as AgentVariable[];
  const replace = (text: string) => text.replace(/\{\{([A-Za-z][A-Za-z0-9_]*)\}\}/g,
    (token, name) => renames.has(name) ? '{{' + renames.get(name) + '}}' : token);
  form.value.instructions = replace(form.value.instructions);
  form.value.openingStatement = replace(form.value.openingStatement);
  agentDirty.value = true;
}

watch(
  () => [props.open, props.app, props.initialGraphJson] as const,
  ([open, app, graphJson]) => {
    if (!open || !app) return;
    loadAgentInputs(app);
    form.value = {
      name: app.name ?? '',
      instructions: app.instructions ?? '',
      openingStatement: app.openingStatement ?? '',
      modelName: app.modelName ?? '',
      modelProvider: app.modelProvider ?? '',
      modelSelection: hydrateSelection(app),
      ...hydrateAgentCapabilities(app),
      runtimeType: app.runtimeType ?? 'AGENTSCOPE', runtimeRef: app.runtimeRef ?? '',
      strategy: app.strategy ?? 'REACT', maxIterations: app.maxIterations ?? 6,
      maxModelCalls: app.maxModelCalls ?? 0, maxToolCalls: app.maxToolCalls ?? 0, maxTotalTokens: app.maxTotalTokens ?? 0,
      memoryEnabled: app.memoryEnabled ?? true, memoryWindow: app.memoryWindow ?? 20,
      skillIds: safeParseArray(app.skillIdsJson),
      datasetIds: safeParseArray(app.datasetIdsJson),
      retrievalConfigJson: app.retrievalConfigJson ?? '',
      // Graph now flows via the `initialGraphJson` prop — the host fetches the
      // draft from /apps/{id}/workflow/draft and passes it in. AgentEntity no
      // longer carries the graph itself.
      graphJson: graphJson ?? '',
      vision: false,
      metadataFilter: false,
    };
    nav.value = 'orchestrate';
    previewMessages.value = [];
    previewInput.value = '';
  },
  { immediate: true },
);

function safeParseArray(json?: string): string[] {
  if (!json) return [];
  try {
    const v = JSON.parse(json);
    return Array.isArray(v) ? v.map(String) : [];
  } catch {
    return [];
  }
}

// ---------------------------------------------------------------------------
// Flow designer wiring — host slots in @agent-start/agent-flow's FlowDesigner
// via `#designer`, hands us a `registerDesigner(inst)` callback so we can
// call getFlowInfo() / reloadGraph() without a hard dep.
// ---------------------------------------------------------------------------
const designerRef = ref<null | {
  getFlowInfo: () => unknown;
  openInvocation?: () => void;
  reloadGraph: (g: unknown) => void;
}>(null);

// ---------------------------------------------------------------------------
// Save handler.
//
// Two-phase Dify parity:
//   - "保存" (submitSave)  — persists the current canvas as the mutable draft.
//                            App metadata → /agents/{id}; graph → the draft.
//   - "发布" (submitPublish) — saves first, then asks the host to snapshot the
//                              draft as an immutable published workflow.
// ---------------------------------------------------------------------------
const saving = ref(false);
const publishing = ref(false);

function collectSavePayload() {
  if (!props.app) return null;
  let graphJson: string | undefined;
  if (isFlowMode.value) {
    try {
      const graph = designerRef.value?.getFlowInfo() as { nodes?: unknown[]; edges?: unknown[] } | undefined;
      if (!graph?.nodes?.length || !Array.isArray(graph.edges)) throw new Error();
      graphJson = JSON.stringify(graph);
    } catch {
      message.error('流程画布尚未加载完成，无法保存或发布');
      return null;
    }
  }
  // Prefer the picker's selection (it also carries the parameter drawer's
  // completionParams — temperature / topP / maxTokens / thinkingMode / …).
  // Falls back to any pre-existing flat modelName/modelProvider values so a
  // save that never re-opened the picker still round-trips the previous model.
  const sel = form.value.modelSelection;
  const modelSettings =
    sel?.completionParams && Object.keys(sel.completionParams).length > 0
      ? sel.completionParams
      : undefined;
  return {
    appId: props.app.id,
    mode: props.app.mode ?? 'agent',
    graphJson,
    userInputForm: props.app.mode === 'agent' && agentInputs.value
      ? JSON.parse(JSON.stringify(agentInputs.value)) : undefined,
    name: form.value.name,
    instructions: form.value.instructions,
    openingStatement: form.value.openingStatement,
    modelName: sel?.modelName || form.value.modelName || undefined,
    modelProvider:
      sel?.providerName || sel?.provider || form.value.modelProvider || undefined,
    modelSelection: sel?.providerName ? sel : undefined,
    // Flat blob the backend persists on app_model_configs.configs. Vendor
    // translation of thinkingMode into enable_thinking / think / thinking.type
    // happens server-side in AgentChatOptionsFactory.
    modelSettings,
    ...serializeAgentCapabilities(form.value, form.value.retrievalConfigJson, props.app.agentModeJson),
    runtimeType: form.value.runtimeType, runtimeRef: form.value.runtimeRef,
    strategy: form.value.strategy, maxIterations: form.value.maxIterations,
    maxModelCalls: form.value.maxModelCalls, maxToolCalls: form.value.maxToolCalls, maxTotalTokens: form.value.maxTotalTokens,
    memoryEnabled: form.value.memoryEnabled, memoryWindow: form.value.memoryWindow,
    skillIds: form.value.skillIds,
    datasetIds: form.value.datasetIds,
  };
}

async function submitSave() {
  const payload = collectSavePayload();
  if (!payload) return;
  saving.value = true;
  try {
    emit('save', payload);
  } finally {
    saving.value = false;
  }
}

async function submitPublish() {
  const payload = collectSavePayload();
  if (!payload) return;
  if (payload.graphJson) {
    const issue = invocationIssues(JSON.parse(payload.graphJson))[0];
    if (issue) return message.error(issue.message);
  }
  publishing.value = true;
  try {
    // Persist the current draft first so the snapshot captures what the user
    // sees on screen. Host is responsible for awaiting the save before firing
    // the publish (see /agent/list.vue::onDrawerSave + onDrawerPublish).
    emit('publish', payload);
  } finally {
    publishing.value = false;
  }
}

function close() {
  emit('update:open', false);
}

// ---------------------------------------------------------------------------
// 发布 dropdown menu — Dify workspace parity.
//
// Clicking 发布 opens a menu with:
//   ▸ 最新发布 header (last-published timestamp + 恢复 button)
//   ▸ 发布更新 primary action (Ctrl+Shift+P shortcut)
//   ▸ 运行 / 嵌入网站 / 在"探索"中打开 / 访问 API quick links
//   ▸ 发布到市场 (marketplace push)
//
// Each quick-link emits a dedicated event so the host wires it to whatever
// route / modal makes sense — the drawer stays UI-only.
// ---------------------------------------------------------------------------
const publishMenuOpen = ref(false);
const publishMenuRef = ref<HTMLElement | null>(null);

function togglePublishMenu() {
  publishMenuOpen.value = !publishMenuOpen.value;
}
function closePublishMenu() {
  publishMenuOpen.value = false;
}

// ---------------------------------------------------------------------------
// Top-left brand popover — click the caret next to the app name to reveal
// the Dify-style "basic info" panel (编辑信息 / 复制 / 导出 DSL / …更多,
// then Web App / 后端服务 API / MCP 服务 status blocks).
// ---------------------------------------------------------------------------
const brandMenuOpen = ref(false);
const brandMenuRef = ref<HTMLElement | null>(null);

function toggleBrandMenu() {
  brandMenuOpen.value = !brandMenuOpen.value;
}
function closeBrandMenu() {
  brandMenuOpen.value = false;
}

/** Public Web-App URL under the drawer's own origin — Dify parity. */
const webAppUrl = computed(() => {
  if (!props.app?.id || typeof window === 'undefined') return '';
  return `${window.location.origin}/embed/agent/${props.app.id}`;
});
/** The SDK appends /chat/completions itself. The MCP base remains unversioned. */
const apiBaseUrl = computed(() => {
  const origin = typeof window === 'undefined' ? 'http://localhost:18090' : window.location.origin;
  const base = new URL(props.apiBase || '/', origin);
  return `${base.origin}${base.pathname.replace(/\/+$/, '')}/agent-start`;
});
const sdkBaseUrl = computed(() => `${apiBaseUrl.value}/v1`);
const apiModel = computed(() => props.app?.appCode?.trim() || 'app-runtime');

const apiEndpoints = computed<ApiEndpoint[]>(() => {
  const base = sdkBaseUrl.value.replace(/'/g, '%27');
  const auth = '-H "Authorization: Bearer $AGENTSTART_API_KEY"';
  const model = JSON.stringify(apiModel.value).replace(/'/g, '\\u0027');
  return [
    {
      id: 'chat-completions',
      title: '发起对话',
      method: 'POST',
      path: '/chat/completions',
      description:
        'stream 为 true 时以 SSE 返回增量文本，以 [DONE] 结束。改为 false 可一次获取 JSON 回复。',
      code: `curl -N -X POST '${base}/chat/completions' \\
  ${auth} \\
  -H 'Content-Type: application/json' \\
  --data-raw '{
    "model": ${model},
    "messages": [{"role": "user", "content": "你好"}],
    "stream": true
  }'`,
    },
    {
      id: 'models',
      title: '查询应用模型',
      method: 'GET',
      path: '/models',
      description: '使用返回的 data[0].id 作为 model。每把密钥只对应一个应用。',
      code: `curl '${base}/models' ${auth}`,
    },
    {
      id: 'invocation-config',
      title: '查询调用参数',
      method: 'GET',
      path: '/invocation-config',
      description: '应用开放参数时，将返回的 data.revision 和参数值分别放入聊天请求的 data.configRevision 和 data.parameters。',
      code: `curl '${base}/invocation-config' ${auth}`,
    },
  ];
});

const apiEnabled = ref(false);
const pendingApiChanges = ref(new Set<string>());
const apiSaving = computed(() => pendingApiChanges.value.has(props.app?.id ?? ''));
watch([() => props.app?.id, () => props.app?.enableApi], () => {
  apiEnabled.value = props.app?.enableApi === true;
}, { immediate: true });
const apiReady = computed(() => apiEnabled.value && props.app?.published === true &&
  props.app.status?.toLowerCase() !== 'disabled');
const apiStatus = computed(() => {
  if (apiSaving.value) return '保存中…';
  if (!apiEnabled.value) return '未开启';
  if (props.app?.status?.toLowerCase() === 'disabled') return '应用已停用';
  return apiReady.value ? '已开启' : '已开启，待发布';
});

async function updateApiAccess(enableApi: boolean) {
  const appId = props.app?.id;
  if (!appId || !props.api.updateApiAccess || apiSaving.value || enableApi === apiEnabled.value) return;
  pendingApiChanges.value.add(appId);
  try {
    const result = await props.api.updateApiAccess(appId, enableApi);
    if (props.app?.id === appId) apiEnabled.value = result.enableApi;
  } catch (error) {
    if (props.app?.id === appId) {
      message.error(error instanceof Error ? error.message : '保存 API 开关失败');
    }
  } finally {
    pendingApiChanges.value.delete(appId);
  }
}

/** Web App and MCP switches are still local previews. */
const brandWebAppOn = ref(true);
const brandMcpOn = ref(false);

async function copyToClipboard(text: string) {
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    // silently no-op — the drawer stays UI-only
  }
}

function onBrandEdit() {
  if (!props.app) return;
  emit('editInfo', { appId: props.app.id });
  closeBrandMenu();
}
function onBrandDuplicate() {
  if (!props.app) return;
  emit('duplicate', { appId: props.app.id });
  closeBrandMenu();
}
function onBrandExport() {
  if (!props.app) return;
  emit('exportDsl', { appId: props.app.id });
  closeBrandMenu();
}

const latestPublished = computed(() => props.workflowHistory[0] ?? null);
const publishedAgo = computed(() => relativeTime(latestPublished.value?.createdAt));
const historyOpen = ref(false);

function relativeTime(ts?: string | number | null): string {
  if (!ts) return '刚刚';
  const d = new Date(normalizeDateTime(ts));
  const t = d.getTime();
  if (Number.isNaN(t)) return String(ts);
  const diff = Date.now() - t;
  if (diff < 60_000) return '刚刚';
  const mins = Math.floor(diff / 60_000);
  if (mins < 60) return `${mins} 分钟前`;
  const hours = Math.floor(diff / 3_600_000);
  if (hours < 24) return `${hours} 小时前`;
  const days = Math.floor(diff / 86_400_000);
  if (days < 30) return `${days} 天前`;
  const months = Math.floor(days / 30);
  if (months < 12) return `${months} 个月前`;
  return `${Math.floor(months / 12)} 年前`;
}

/** Java LocalDateTime may contain nanoseconds, while browsers accept milliseconds reliably. */
function normalizeDateTime(ts: string | number): string | number {
  return typeof ts === 'string'
    ? ts.replace(/(\.\d{3})\d+$/, '$1')
    : ts;
}

function formatDateTime(ts?: string | number | null): string {
  if (!ts) return '--';
  const date = new Date(normalizeDateTime(ts));
  if (Number.isNaN(date.getTime())) return String(ts).replace('T', ' ').split('.')[0];
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

async function onPublishUpdate() {
  closePublishMenu();
  await submitPublish();
}
function onRestore() {
  if (!props.app) return;
  historyOpen.value = true;
  closePublishMenu();
}
function restoreSnapshot(snapshotId: string) {
  if (!props.app) return;
  emit('restore', { appId: props.app.id, snapshotId });
  historyOpen.value = false;
}
function onRun() {
  if (!props.app) return;
  emit('run', { appId: props.app.id });
  closePublishMenu();
}
function onEmbed() {
  if (!props.app) return;
  emit('embed', { appId: props.app.id });
  closePublishMenu();
}
function onOpenInExplore() {
  if (!props.app) return;
  emit('openInExplore', { appId: props.app.id });
  closePublishMenu();
}
function onAccessApi() {
  nav.value = 'api';
  closeBrandMenu();
  closePublishMenu();
}
function onPublishToMarket() {
  if (!props.app) return;
  emit('publishToMarket', { appId: props.app.id });
  closePublishMenu();
}

function onDocClick(e: MouseEvent) {
  if (publishMenuOpen.value) {
    const wrap = publishMenuRef.value;
    if (wrap && !wrap.contains(e.target as Node)) closePublishMenu();
  }
}
function onDocKeydown(e: KeyboardEvent) {
  if (!props.open) return;
  if (e.key === 'Escape' && publishMenuOpen.value) {
    closePublishMenu();
    return;
  }
  if (e.key === 'Escape' && brandMenuOpen.value) {
    closeBrandMenu();
    return;
  }
  // Ctrl+Shift+P → publish update, matches Dify's shortcut hint.
  const key = e.key.toLowerCase();
  if ((e.ctrlKey || e.metaKey) && e.shiftKey && key === 'p') {
    e.preventDefault();
    void submitPublish();
  }
}

onMounted(() => {
  document.addEventListener('mousedown', onDocClick);
  document.addEventListener('keydown', onDocKeydown);
});
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocClick);
  document.removeEventListener('keydown', onDocKeydown);
});

// ---------------------------------------------------------------------------
// Preview chat (chat / agent / completion modes only).
// ---------------------------------------------------------------------------
const previewSending = ref(false);

function sendPreview() {
  const q = previewInput.value.trim();
  if (!q || !props.app || previewSending.value) return;
  previewMessages.value.push({ role: 'user', content: q });
  previewMessages.value.push({ role: 'assistant', content: '' });
  const idx = previewMessages.value.length - 1;
  previewInput.value = '';
  previewSending.value = true;
  emit('preview', {
    appId: props.app.id,
    query: q,
    onChunk: (text) => {
      const m = previewMessages.value[idx];
      if (m) m.content = (m.content ?? '') + text;
    },
    onDone: () => {
      previewSending.value = false;
    },
    onError: (msg) => {
      const m = previewMessages.value[idx];
      if (m) {
        m.content = msg;
        m.failed = true;
      }
      previewSending.value = false;
    },
  });
}

// ---------------------------------------------------------------------------
// Variable list (a Dify-parity concept — parses out `{{#user.xxx#}}` variables
// used by the prompt into a form-editable list). Editing is delegated to
// VariableEditorModal to match the flow designer's StartNode UX — same shape,
// same interaction, no more inline single-line inputs.
// ---------------------------------------------------------------------------
const variableEditorRef = ref<InstanceType<typeof VariableEditorModal> | null>(
  null,
);

function openVariableEditor(item?: AgentVariable) {
  if (props.app?.mode === 'agent') return openAgentInputs(item ? 'edit' : 'add', item ? variables.value.indexOf(item) : undefined);
  variableEditorRef.value?.open(item);
}

function onVariableSubmit(payload: AgentVariable) {
  const items = variables.value;
  const idx = items.findIndex((v) => v.id === payload.id);
  if (idx === -1) items.push(payload);
  else items[idx] = { ...payload };
}

function removeVariable(i: number) {
  if (props.app?.mode === 'agent') return openAgentInputs('remove', i);
  variables.value.splice(i, 1);
}

/**
 * 把 AgentVariable 转成 ChatIframePanel 需要的 ChatDebugVariable。
 * 类型统一小写；defaultValue 直接透传，由 ChatIframePanel 内部按类型解析。
 */
const chatDebugVariables = computed<ChatDebugVariable[]>(() =>
  variables.value
    .filter((v, index) => !!v.name && !(configured(agentInputs.value) && agentInputs.value?.variables?.[index]?.ui?.exposed))
    .map((v) => ({
      name: v.name,
      label: v.label || v.name,
      type: (v.type || 'string').toLowerCase(),
      required: !!v.required,
      description: v.description,
      defaultValue: v.defaultValue,
    })),
);

// ---------------------------------------------------------------------------
// 「调试」按钮 & 浮层 — 挂在抽屉顶部保存/发布按钮之前。
// 非 flow 模式的调试聊天在右侧编排面板里常驻，不需要再弹浮层；flow 模式
// (workflow / chatflow) 画布占满整屏，才用这个按钮开右侧浮层。
// ---------------------------------------------------------------------------
const debugPanelOpen = ref(false);
const chatflowTraceExpanded = ref(false);
const chatflowTraceRef = ref<InstanceType<typeof ChatflowExecutionTrace> | null>(null);
/**
 * 每次打开按当前时间刷新，用作 ChatIframePanel 的 key，强制重挂 iframe：
 * 用户改完变量之后再点一次「调试」希望是"新一轮"，避免旧会话残留。
 */
const debugSessionSuffix = ref(0);

/** 从当前画布上的 START 节点抽出 variables，转成 ChatDebugVariable。 */
const flowDebugVariables = computed<ChatDebugVariable[]>(() => {
  if (!isFlowMode.value) return [];
  const info = designerRef.value?.getFlowInfo?.() as
    | { nodes?: Array<{ type?: string; data?: any }> }
    | undefined;
  const startNode = info?.nodes?.find(
    (n) => String(n?.type ?? '').toUpperCase() === 'START',
  );
  const raw = startNode?.data?.variables;
  if (!Array.isArray(raw)) return [];
  return raw
    .filter((v: any) => v && v.name && !(props.app?.mode === 'chatflow' &&
      configured(startNode?.data) && (v.ui?.exposed || v.name === 'query')))
    .map((v: any) => ({
      name: String(v.name),
      label: v.label ? String(v.label) : String(v.name),
      type: v.type ? String(v.type).toLowerCase() : 'string',
      required: !!v.required,
      description: v.description ? String(v.description) : undefined,
      defaultValue: v.defaultValue ?? v.value,
    }));
});

const workflowDebugGraph = computed<Record<string, unknown>>(() =>
  (designerRef.value?.getFlowInfo?.() ?? {}) as Record<string, unknown>,
);

const syncingDebug = ref(false);
const loadedGraph = computed(() => {
  try { return JSON.parse(props.initialGraphJson || '{}'); }
  catch { return undefined; }
});
async function openDebug() {
  if (!isWorkflowMode.value && !props.chatConfig?.src) return;
  if (syncingDebug.value) return;
  const appId = props.app?.id;
  const graph = designerRef.value?.getFlowInfo?.() as { nodes: any[]; edges: any[] } | undefined;
  const syncChatflow = props.app?.mode === 'chatflow' &&
    (configured(startOf(graph)?.data) || configured(startOf(loadedGraph.value)?.data));
  if (syncChatflow && graph && appId && props.api?.saveWorkflowDraft) {
    const issue = invocationIssues(graph)[0];
    if (issue) return message.error(issue.message);
    syncingDebug.value = true;
    try {
      await props.api.saveWorkflowDraft(appId, graph);
      if (props.app?.id !== appId || !props.open) return;
    } catch (error: any) {
      message.error(error?.message || '草稿同步失败，请保存后重新调试');
      return;
    } finally { syncingDebug.value = false; }
  } else if (syncChatflow) {
    if (!graph || JSON.stringify(graph.nodes) !== JSON.stringify(loadedGraph.value?.nodes)
      || JSON.stringify(graph.edges) !== JSON.stringify(loadedGraph.value?.edges)) {
      message.error('请先保存调用参数再调试');
      return;
    }
  }
  debugSessionSuffix.value = Date.now();
  chatflowTraceExpanded.value = false;
  debugPanelOpen.value = true;
}
function closeDebug() {
  debugPanelOpen.value = false;
}

// ---------------------------------------------------------------------------
// 浮动 & 拖动 —— 面板浮在抽屉右上层，不加蒙版；用户可拖 header 换位。
// 位置写入 localStorage，多次打开维持上次位置；resize 视口时夹回可视区。
// ---------------------------------------------------------------------------
const DEBUG_POS_KEY = 'agent-start-debug-panel-pos';
/**
 * 普通工作流和 CHATFLOW 默认与 ChatIframePanel 同宽；仅展开执行过程时加倍。
 * 拖动夹取必须用同一个值计算，否则会按旧宽度把面板推出屏幕。
 */
function debugPanelW(): number {
  const fullWidth = Math.min(920, Math.round(window.innerWidth * 0.92));
  return props.app?.mode === 'chatflow' && chatflowTraceExpanded.value
    ? fullWidth
    : Math.min(460, fullWidth);
}
const DEBUG_PANEL_H_RATIO = 0.86; // 相对抽屉高度的比例
const DRAG_HANDLE_HEIGHT = 46; // 与 ChatIframePanel .cip-head 保持一致
const DRAG_MARGIN = 8;

const debugPos = ref<{ left: number; top: number } | null>(null);
const debugDragging = ref(false);
let debugDragStart:
  | { pointerX: number; pointerY: number; origLeft: number; origTop: number }
  | null = null;

function clampDebugPos(pos: { left: number; top: number }): {
  left: number;
  top: number;
} {
  const w = debugPanelW();
  const h = Math.max(320, Math.round(window.innerHeight * DEBUG_PANEL_H_RATIO));
  const maxLeft = Math.max(DRAG_MARGIN, window.innerWidth - w - DRAG_MARGIN);
  const maxTop = Math.max(DRAG_MARGIN, window.innerHeight - h - DRAG_MARGIN);
  return {
    left: Math.min(Math.max(DRAG_MARGIN, pos.left), maxLeft),
    top: Math.min(Math.max(DRAG_MARGIN, pos.top), maxTop),
  };
}

function loadDebugPos(): { left: number; top: number } | null {
  try {
    const raw = window.localStorage.getItem(DEBUG_POS_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    if (
      !parsed ||
      typeof parsed.left !== 'number' ||
      typeof parsed.top !== 'number'
    ) {
      return null;
    }
    return clampDebugPos(parsed);
  } catch {
    return null;
  }
}

function saveDebugPos(pos: { left: number; top: number }) {
  try {
    window.localStorage.setItem(DEBUG_POS_KEY, JSON.stringify(pos));
  } catch {
    /* localStorage 不可用则退化为仅本次会话生效 */
  }
}

/** 默认落在抽屉右上角（右缘留 24px、header 下 80px） */
function defaultDebugPos(): { left: number; top: number } {
  return clampDebugPos({
    left: window.innerWidth - debugPanelW() - 24,
    top: 80,
  });
}

function toggleChatflowTrace() {
  const oldWidth = debugPanelW();
  const oldLeft = debugPos.value?.left;
  chatflowTraceExpanded.value = !chatflowTraceExpanded.value;
  if (oldLeft !== undefined) {
    // 扩缩时固定右边缘，避免聊天窗在屏幕上跳动。
    debugPos.value = clampDebugPos({
      left: oldLeft + oldWidth - debugPanelW(),
      top: debugPos.value!.top,
    });
  }
}

function onChatflowEvent(payload: { name: string; data?: unknown }) {
  chatflowTraceRef.value?.receive(payload);
}

function onDebugPanelPointerDown(e: PointerEvent) {
  // 只从"顶部 handle 区域"起手，避开按钮 / iframe / 变量气泡卡里的输入
  const el = e.target as HTMLElement | null;
  if (!el) return;
  if (
    el.closest(
      'button, input, textarea, select, a, iframe, .cip-var-panel',
    )
  ) {
    return;
  }
  const panelEl = e.currentTarget as HTMLElement;
  const rect = panelEl.getBoundingClientRect();
  if (e.clientY - rect.top > DRAG_HANDLE_HEIGHT) return;
  // 首次拖动时把面板从 CSS 的 right 定位切成 left/top 定位
  if (!debugPos.value) {
    debugPos.value = clampDebugPos({ left: rect.left, top: rect.top });
  }
  debugDragStart = {
    pointerX: e.clientX,
    pointerY: e.clientY,
    origLeft: debugPos.value.left,
    origTop: debugPos.value.top,
  };
  debugDragging.value = true;
  panelEl.setPointerCapture?.(e.pointerId);
  e.preventDefault();
}

function onDebugPanelPointerMove(e: PointerEvent) {
  if (!debugDragging.value || !debugDragStart) return;
  debugPos.value = clampDebugPos({
    left: debugDragStart.origLeft + (e.clientX - debugDragStart.pointerX),
    top: debugDragStart.origTop + (e.clientY - debugDragStart.pointerY),
  });
}

function onDebugPanelPointerUp(e: PointerEvent) {
  if (!debugDragging.value) return;
  debugDragging.value = false;
  debugDragStart = null;
  (e.currentTarget as HTMLElement).releasePointerCapture?.(e.pointerId);
  if (debugPos.value) saveDebugPos(debugPos.value);
}

/** 打开时装填初始坐标（之前拖过 → 恢复；否则默认右上角） */
watch(
  () => debugPanelOpen.value,
  (open) => {
    if (open) {
      debugPos.value = loadDebugPos() ?? defaultDebugPos();
    }
  },
);

function onWindowResizeForDebugPos() {
  if (!debugPanelOpen.value || !debugPos.value) return;
  const clamped = clampDebugPos(debugPos.value);
  if (clamped.left !== debugPos.value.left || clamped.top !== debugPos.value.top) {
    debugPos.value = clamped;
    saveDebugPos(clamped);
  }
}

onMounted(() => {
  window.addEventListener('resize', onWindowResizeForDebugPos);
});
onBeforeUnmount(() => {
  window.removeEventListener('resize', onWindowResizeForDebugPos);
});

function variableTypeLabel(type: AgentVariable['type']): string {
  switch (type) {
    case 'boolean':
      return 'Boolean';
    case 'number':
      return 'Number';
    case 'array':
      return 'Array';
    case 'object':
      return 'Object';
    case 'file':
      return 'File';
    default:
      return 'String';
  }
}
</script>

<template>
  <Drawer
    :open="open"
    class="dr-app-drawer"
    width="100vw"
    :closable="false"
    :mask-closable="false"
    :body-style="{ padding: '0', overflow: 'hidden' }"
    @update:open="emit('update:open', $event)"
  >
      <template #title>
          <div class="dr-brand">
            <div class="dr-icon-sm"><AppGlyph :mode="app?.mode" :name="app?.name" :icon="app?.icon" :background="app?.iconBackground" /></div>
            <div class="dr-title-inline">
              <span class="dr-title">{{ form.name || app?.name }}</span>
              <span class="dr-mode-badge">{{ modeLabel }}</span>
            </div>
          </div>
      </template>
      <template #extra>
          <div class="dr-header-right">
            <!-- Model picker (right-side of the header) — hidden for workflow
                 mode: the model is selected per-node inside the canvas (each
                 LLM/Agent node has its own model config), so a drawer-level
                 picker would be misleading. Chat / chatflow / agent modes still
                 show it as the app-wide default. -->
            <div v-if="!isFlowMode" class="dr-header-model">
              <span v-if="agentModel" class="dr-var-tag">用户选择 · {{ agentModel.label || agentModel.name }}</span>
              <ModelPickerPopover v-else
                :model-value="form.modelSelection"
                model-type="LLM"
                :tenant-id="tenantId"
                placement="bottomRight"
                :width="380"
                placeholder="选择模型"
                @update:model-value="onPickModel"
              />
            </div>

            <div class="dr-actions">
            <AsShadcnButton v-if="evaluate && app && (isFlowMode || app.mode === 'agent')" variant="ghost"
              class="dr-btn dr-btn-secondary" :disabled="saving || publishing" title="评测已保存的草稿或发布版本"
              @click="evaluate({ appId: app.id })">
              <AuditOutlined class="dr-btn-icon" /><span>评测</span>
            </AsShadcnButton>
            <AsShadcnButton v-if="isFlowMode && designerRef?.openInvocation" variant="ghost"
              :disabled="syncingDebug" class="dr-btn dr-btn-secondary" @click="closeDebug(); designerRef.openInvocation()">
              <SlidersOutlined class="dr-btn-icon" /><span>调用参数</span>
            </AsShadcnButton>
            <AsShadcnButton v-if="app?.mode === 'agent'" variant="ghost" class="dr-btn dr-btn-secondary"
              @click="openAgentInputs()">
              <SlidersOutlined class="dr-btn-icon" /><span>调用参数</span>
            </AsShadcnButton>
            <!-- 「调试」— 只在 flow 模式露出（agent/chat 已经在右侧编排面板里
                 常驻 ChatIframePanel，不需要再叠层）。宿主没配 chatConfig 时
                 disabled + 提示 —— 避免用户点了没反应。 -->
            <AsShadcnButton variant="ghost"
              v-if="isFlowMode"
              class="dr-btn dr-btn-secondary"
              :class="{ 'dr-btn-active': debugPanelOpen }"
              :disabled="syncingDebug || (!isWorkflowMode && !chatConfig?.src)"
              :title="isWorkflowMode ? '打开工作流调试' : (chatConfig?.src ? '已启用调用参数时，先同步草稿再打开聊天调试' : '未配置调试 iframe：宿主传入 :chat-config 即可启用')"
              @click="openDebug"
            >
              <BugOutlined class="dr-btn-icon dr-btn-icon-debug" />
              <span>{{ syncingDebug ? '同步中…' : '调试' }}</span>
            </AsShadcnButton>
            <AsShadcnButton variant="ghost"
              class="dr-btn dr-btn-secondary"
              :disabled="saving || publishing || (isFlowMode && !designerRef)"
              @click="submitSave"
            >
              <SaveOutlined class="dr-btn-icon" />
              <span>{{ saving ? '保存中…' : '保存' }}</span>
            </AsShadcnButton>
            <div ref="publishMenuRef" class="dr-publish-wrap">
              <AsShadcnButton variant="ghost"
                class="dr-btn dr-btn-primary dr-publish-btn"
                :class="{ 'dr-publish-btn-open': publishMenuOpen }"
                :disabled="saving || publishing || (isFlowMode && !designerRef)"
                @click="togglePublishMenu"
              >
                <RocketOutlined class="dr-btn-icon" />
                <span>{{ publishing ? '发布中…' : '发布' }}</span>
                <span class="dr-publish-caret" aria-hidden="true">▾</span>
              </AsShadcnButton>

              <div v-if="publishMenuOpen" class="dr-publish-popover">
              <div class="dr-publish-menu hud-panel">
                <div class="dr-publish-head">
                  <div class="dr-publish-head-title">最新发布</div>
                  <div class="dr-publish-head-row">
                    <span class="dr-publish-head-time">
                      {{ latestPublished ? `发布于 ${publishedAgo}` : '尚未发布' }}
                    </span>
                    <AsShadcnButton variant="ghost" class="dr-publish-restore" :disabled="!latestPublished" @click="onRestore">
                      恢复
                    </AsShadcnButton>
                  </div>
                </div>

                <AsShadcnButton variant="ghost"
                  class="dr-publish-primary"
                  :disabled="saving || publishing || (isFlowMode && !designerRef)"
                  @click="onPublishUpdate"
                >
                  <span class="dr-publish-primary-main">
                    <CloudUploadOutlined class="dr-publish-primary-icon" />
                    <span>{{ publishing ? '发布中…' : '发布更新' }}</span>
                  </span>
                  <span class="dr-publish-shortcut">
                    <kbd>Ctrl</kbd>
                    <kbd>⇧</kbd>
                    <kbd>P</kbd>
                  </span>
                </AsShadcnButton>

                <div class="dr-publish-divider" />

                <AsShadcnButton variant="ghost" class="dr-publish-item" @click="onRun">
                  <PlayCircleOutlined class="dr-publish-item-icon" />
                  <span class="dr-publish-item-label">运行</span>
                  <span class="dr-publish-item-arrow">↗</span>
                </AsShadcnButton>
                <AsShadcnButton variant="ghost" class="dr-publish-item" @click="onEmbed">
                  <CodeOutlined class="dr-publish-item-icon" />
                  <span class="dr-publish-item-label">嵌入网站</span>
                  <span class="dr-publish-item-arrow">↗</span>
                </AsShadcnButton>
                <AsShadcnButton variant="ghost" class="dr-publish-item" @click="onOpenInExplore">
                  <CompassOutlined class="dr-publish-item-icon" />
                  <span class="dr-publish-item-label">在“探索”中打开</span>
                  <span class="dr-publish-item-arrow">↗</span>
                </AsShadcnButton>
                <AsShadcnButton variant="ghost" class="dr-publish-item" @click="onAccessApi">
                  <ApiOutlined class="dr-publish-item-icon" />
                  <span class="dr-publish-item-label">访问 API</span>
                  <span class="dr-publish-item-arrow">↗</span>
                </AsShadcnButton>

                <div class="dr-publish-divider" />

                <AsShadcnButton variant="ghost" class="dr-publish-item" @click="onPublishToMarket">
                  <ShopOutlined class="dr-publish-item-icon" />
                  <span class="dr-publish-item-label">发布到市场</span>
                  <span class="dr-publish-item-arrow">↗</span>
                </AsShadcnButton>
              </div>
              </div>
              <div v-if="historyOpen" class="dr-history-mask" @click.self="historyOpen = false">
                <section class="dr-history-panel">
                  <header class="dr-history-header">
                    <strong>发布历史</strong>
                    <AsShadcnButton variant="ghost" class="dr-history-close" @click="historyOpen = false">×</AsShadcnButton>
                  </header>
                  <div v-if="workflowHistory.length === 0" class="dr-history-empty">暂无发布记录</div>
                  <div v-else class="dr-history-list">
                    <article v-for="item in workflowHistory" :key="item.id" class="dr-history-item">
                      <div class="dr-history-info">
                        <strong>{{ item.markedName || item.version || '发布版本' }}</strong>
                        <span>{{ formatDateTime(item.createdAt) }}（{{ relativeTime(item.createdAt) }}）</span>
                        <p v-if="item.markedComment">{{ item.markedComment }}</p>
                      </div>
                      <AsShadcnButton variant="ghost" class="dr-publish-restore" @click="restoreSnapshot(item.id)">恢复此版本</AsShadcnButton>
                    </article>
                  </div>
                </section>
              </div>
            </div>
            <AsShadcnButton variant="ghost" class="dr-btn dr-btn-ghost" title="关闭" @click="close">
              <span class="dr-btn-icon dr-btn-icon-x" aria-hidden="true">✕</span>
              <span>关闭</span>
            </AsShadcnButton>
            </div>
          </div>
      </template>

      <div class="dr-panel">

        <!-- ==== Two-column body: LEFT rail + MAIN content ==== -->
        <div class="dr-body">
          <!-- ── LEFT rail: app info card + 4-nav ── -->
          <aside class="dr-rail" :class="{ 'dr-rail-collapsed': collapsed }">
            <!-- App info card — click the ⋯ icon (top-right on hover) to open
                 the basic-info popover (Web App / API / MCP status). -->
            <AsShadcnCard
              ref="brandMenuRef"
              class="dr-info-card"
              :class="{ 'dr-info-card-active': brandMenuOpen }"
            >
              <Popover v-model:open="brandMenuOpen"><PopoverTrigger as-child><AsShadcnButton variant="ghost"
                v-show="!collapsed"
                type="button"
                class="dr-info-trigger"
                :class="{ 'dr-info-trigger-open': brandMenuOpen }"
                :title="brandMenuOpen ? '收起基本信息' : '展开基本信息'"
              >
                ⋯
              </AsShadcnButton></PopoverTrigger><PopoverContent side="right" align="start" :side-offset="12" class="dr-brand-panel as-info-popover" @click.stop>
                <!-- Header: icon + name + mode -->
                <div class="dr-bp-head">
                  <div class="dr-bp-icon"><AppGlyph :mode="app?.mode" :name="app?.name" :icon="app?.icon" :background="app?.iconBackground" /></div>
                  <div class="dr-bp-title-wrap">
                    <div class="dr-bp-title">{{ form.name || app?.name }}</div>
                    <div class="dr-bp-mode">{{ modeLabel }}</div>
                  </div>
                </div>

                <!-- Quick actions row -->
                <div class="dr-bp-actions">
                  <AsShadcnButton variant="ghost" class="dr-bp-action" @click="onBrandEdit">
                    <EditOutlined class="dr-bp-action-icon" aria-hidden="true" />
                    <span>编辑信息</span>
                  </AsShadcnButton>
                  <AsShadcnButton variant="ghost" class="dr-bp-action" @click="onBrandDuplicate">
                    <CopyOutlined class="dr-bp-action-icon" aria-hidden="true" />
                    <span>复制</span>
                  </AsShadcnButton>
                  <AsShadcnButton variant="ghost" class="dr-bp-action" @click="onBrandExport">
                    <DownloadOutlined class="dr-bp-action-icon" aria-hidden="true" />
                    <span>导出 DSL</span>
                  </AsShadcnButton>
                  <AsShadcnButton variant="ghost" class="dr-bp-action">
                    <EllipsisOutlined class="dr-bp-action-icon" aria-hidden="true" />
                    <span>更多</span>
                  </AsShadcnButton>
                </div>

                <!-- Web App section -->
                <section class="dr-bp-section">
                  <div class="dr-bp-section-head">
                    <span class="dr-bp-section-icon dr-bp-section-icon-web">◧</span>
                    <span class="dr-bp-section-title">Web App</span>
                    <span class="dr-bp-status" :class="{ on: brandWebAppOn }">
                      ● {{ brandWebAppOn ? '运行中' : '已停用' }}
                    </span>
                    <label class="inline-flex items-center">
                      <AsShadcnBoolean appearance="switch" type="checkbox" v-model="brandWebAppOn" />

                    </label>
                  </div>
                  <div class="dr-bp-section-label">公开访问 URL</div>
                  <div class="dr-bp-url-row">
                    <span class="dr-bp-url" :title="webAppUrl">{{ webAppUrl }}</span>
                    <AsShadcnButton variant="ghost"
                      class="dr-bp-icon-btn"
                      title="复制链接"
                      @click="copyToClipboard(webAppUrl)"
                    >
                      ⎘
                    </AsShadcnButton>
                    <AsShadcnButton variant="ghost" class="dr-bp-icon-btn" title="二维码">▦</AsShadcnButton>
                    <AsShadcnButton variant="ghost" class="dr-bp-icon-btn" title="刷新">↻</AsShadcnButton>
                  </div>
                  <div class="dr-bp-links">
                    <AsShadcnButton variant="ghost" class="dr-bp-link">↗ 启动</AsShadcnButton>
                    <AsShadcnButton variant="ghost" class="dr-bp-link">◱ 嵌入</AsShadcnButton>
                    <AsShadcnButton variant="ghost" class="dr-bp-link">🎨 定制化</AsShadcnButton>
                    <AsShadcnButton variant="ghost" class="dr-bp-link">⚙ 设置</AsShadcnButton>
                  </div>
                </section>

                <!-- Backend API section -->
                <section class="dr-bp-section">
                  <div class="dr-bp-section-head">
                    <span class="dr-bp-section-icon dr-bp-section-icon-api">🖳</span>
                    <span class="dr-bp-section-title">后端服务 API</span>
                    <span class="dr-bp-status" :class="{ on: apiReady }">
                      ● {{ apiStatus }}
                    </span>
                    <AsShadcnBoolean appearance="switch" aria-label="启用应用 API" :model-value="apiEnabled"
                      :disabled="!api.updateApiAccess || apiSaving" @update:model-value="updateApiAccess" />
                  </div>
                  <div class="dr-bp-section-label">OpenAI SDK 基础地址</div>
                  <div class="dr-bp-url-row">
                    <span class="dr-bp-url" :title="sdkBaseUrl">{{ sdkBaseUrl }}</span>
                    <AsShadcnButton variant="ghost"
                      class="dr-bp-icon-btn"
                      title="复制"
                      @click="copyToClipboard(sdkBaseUrl)"
                    >
                      ⎘
                    </AsShadcnButton>
                  </div>
                  <div class="dr-bp-links">
                    <AsShadcnButton variant="ghost" class="dr-bp-link" @click="onAccessApi">
                      API 文档与密钥
                    </AsShadcnButton>
                  </div>
                </section>

                <!-- MCP Server section -->
                <section class="dr-bp-section">
                  <div class="dr-bp-section-head">
                    <span class="dr-bp-section-icon dr-bp-section-icon-mcp">◈</span>
                    <span class="dr-bp-section-title">MCP 服务</span>
                    <span class="dr-bp-status" :class="{ on: brandMcpOn }">
                      ● {{ brandMcpOn ? '运行中' : '已停用' }}
                    </span>
                    <label class="inline-flex items-center">
                      <AsShadcnBoolean appearance="switch" type="checkbox" v-model="brandMcpOn" />

                    </label>
                  </div>
                  <div class="dr-bp-section-label">服务器的 URL</div>
                  <div class="dr-bp-url-row">
                    <span class="dr-bp-url dr-bp-url-muted">
                      {{ brandMcpOn ? apiBaseUrl + '/mcp' : '···········' }}
                    </span>
                  </div>
                  <div class="dr-bp-links">
                    <AsShadcnButton variant="ghost" class="dr-bp-link">✎ 添加描述</AsShadcnButton>
                  </div>
                </section>
              </PopoverContent></Popover>

              <div class="dr-info-avatar"><AppGlyph :mode="app?.mode" :name="app?.name" :icon="app?.icon" :background="app?.iconBackground" /></div>
              <div v-show="!collapsed" class="dr-info-body">
                <div class="dr-info-name">{{ app?.name }}</div>
                <div v-if="app?.description" class="dr-info-desc">
                  {{ app.description }}
                </div>
                <div v-if="updatedAt" class="dr-info-meta">
                  <time :datetime="app?.updatedAt">更新于 {{ updatedAt }}</time>
                </div>
                <div class="dr-info-tags">
                  <span v-if="app?.published" class="dr-tag dr-tag-live">已发布</span>
                  <span v-else class="dr-tag dr-tag-ver">草稿</span>
                  <span v-if="app?.published && latestPublished?.version" class="dr-tag dr-tag-ver" :title="String(latestPublished.version)">{{ latestPublished.version }}</span>
                </div>
              </div>
              <div v-show="collapsed && app?.published" class="dr-info-collapsed-dot" />


            </AsShadcnCard>

            <!-- Nav items -->
            <nav class="dr-nav">
              <AsShadcnButton variant="ghost"
                v-for="item in [
                  { id: 'orchestrate', icon: AppstoreOutlined, label: '编排' },
                  { id: 'api', icon: ApiOutlined, label: '访问 API' },
                  { id: 'logs', icon: FileTextOutlined, label: '日志与标注' },
                  { id: 'monitor', icon: LineChartOutlined, label: '监测' },
                  { id: 'permissions', icon: SafetyCertificateOutlined, label: '数据权限设置' },
                ] as const"
                :key="item.id"
                :title="item.label"
                :aria-label="item.label"
                :aria-pressed="nav === item.id"
                :class="['dr-nav-item', { on: nav === item.id }]"
                @click="nav = item.id"
              >
                <component :is="item.icon" class="dr-nav-icon" />
                <span v-show="!collapsed" class="dr-nav-label">
                  {{ item.label }}
                </span>
              </AsShadcnButton>
            </nav>

            <AsShadcnButton variant="ghost"
              class="dr-rail-collapse"
              @click="railCollapsed = !collapsed"
              :title="collapsed ? '展开' : '折叠'"
            >
              {{ collapsed ? '»' : '«' }}
            </AsShadcnButton>
          </aside>

          <!-- ── MAIN content ── -->
          <main class="dr-main">
            <!-- 编排 tab -->
            <div v-if="nav === 'orchestrate'" class="dr-orch">
              <!-- Flow modes → full-width designer. Built-in
                   DrawerFlowDesigner covers 99% of use cases; a host that
                   wants full control can still override via the
                   {@code #designer} slot. -->
              <div v-if="isFlowMode" class="dr-flow-slot">
                <slot
                  name="designer"
                  :register-designer="
                    (inst: any) => (designerRef = inst)
                  "
                  :initial-graph-json="form.graphJson"
                >
                  <DrawerFlowDesigner
                    :initial-graph-json="form.graphJson"
                    :app-id="app?.id"
                    :app-mode="app?.mode"
                    :workflow-options-loader="api.listPublishedWorkflowOptions"
                    :register-designer="
                      (inst: any) => (designerRef = inst)
                    "
                  />
                </slot>
              </div>

              <!-- Non-flow modes → 50/50 orchestrate + preview -->
              <div v-else class="dr-chat-split">
                <!-- LEFT: config cards -->
                <section class="dr-config-col">
                  <!-- 提示词 -->
                  <AsShadcnCard class="dr-card">
                    <div class="dr-card-head">
                      <span class="dr-card-title">
                        <span class="dr-card-title-dot" />
                        提示词
                      </span>
                      <AsShadcnButton variant="ghost" class="dr-link-btn">↗ 生成</AsShadcnButton>
                    </div>
                    <AsShadcnTextarea
                      v-model="form.instructions"
                      class="dr-prompt-textarea"
                      placeholder="在这里编写你的提示词，输入「{」插入变量，输入「/」插入提示内容块"
                      rows="8"
                    />
                  </AsShadcnCard>

                  <!-- 变量 —— 与流程设计里 StartNode 的「输入变量」同源，
                       用弹窗编辑，避免行内输入的信息密度低 / 类型不可选。 -->
                  <AsShadcnCard class="dr-card">
                    <div class="dr-card-head">
                      <span class="dr-card-title">
                        <span class="dr-card-title-dot" />
                        变量
                      </span>
                      <AsShadcnButton variant="ghost"
                        class="dr-link-btn dr-link-btn-solid"
                        title="添加变量"
                        aria-label="添加变量"
                        @click="openVariableEditor()"
                      >
                        <PlusOutlined aria-hidden="true" />
                      </AsShadcnButton>
                    </div>
                    <div v-if="variables.length === 0" class="dr-var-empty">
                      尚未配置变量，点击右上角「+」添加。变量可通过
                      <code v-pre>{{ name }}</code>
                      在提示词或开场白中引用。
                    </div>
                    <div v-else class="dr-var-list">
                      <div
                        v-for="(v, i) in variables"
                        :key="v.id ?? i"
                        class="dr-var-item"
                      >
                        <div class="dr-var-left">
                          <span class="dr-var-icon" aria-hidden="true">◈</span>
                          <div class="dr-var-meta">
                            <div class="dr-var-label" :title="v.label || v.name">
                              {{ v.label || v.name || '未命名变量' }}
                            </div>
                            <div class="dr-var-name" :title="v.name">
                              {{ v.name || '—' }}
                            </div>
                          </div>
                        </div>
                        <div class="dr-var-right">
                          <span v-if="configured(agentInputs) && agentInputs?.variables?.[i]?.ui?.exposed" class="dr-var-tag">已开放</span>
                          <span class="dr-var-tag">
                            {{ variableTypeLabel(v.type) }}
                          </span>
                          <span
                            v-if="v.required"
                            class="dr-var-tag dr-var-tag-warn"
                          >
                            必填
                          </span>
                          <AsShadcnButton variant="ghost"
                            class="dr-icon-btn"
                            title="编辑"
                            @click="openVariableEditor(v)"
                          >
                            ✎
                          </AsShadcnButton>
                          <AsShadcnButton variant="ghost"
                            class="dr-icon-btn dr-icon-btn-danger"
                            title="删除"
                            @click="removeVariable(i)"
                          >
                            ✕
                          </AsShadcnButton>
                        </div>
                      </div>
                    </div>
                  </AsShadcnCard>

                  <AsShadcnCard v-if="modeLabel === 'AGENT'" class="dr-card">
                    <AgentExecutionConfig :key="app?.id" v-model="form" />
                  </AsShadcnCard>
                  <AsShadcnCard v-if="['NATIVE', 'AGENTSCOPE'].includes(form.runtimeType)" class="dr-card">
                    <AgentCapabilities :key="app?.id" v-model="form" />
                  </AsShadcnCard>
                  <AsShadcnCard v-if="['NATIVE', 'AGENTSCOPE'].includes(form.runtimeType)" class="dr-card">
                    <AgentKnowledgeConfig :key="app?.id" v-model="form" />
                  </AsShadcnCard>

                  <!-- 视觉 -->
                  <AsShadcnCard class="dr-card dr-card-inline">
                    <div class="dr-card-head dr-card-head-inline">
                      <span class="dr-card-title">
                        <span class="dr-card-title-dot" />
                        视觉
                      </span>
                      <div class="dr-card-actions">
                        <AsShadcnButton variant="ghost" class="dr-link-btn dr-link-muted">⚙ 设置</AsShadcnButton>
                        <label class="inline-flex items-center">
                          <AsShadcnBoolean appearance="switch" v-model="form.vision" type="checkbox" />

                        </label>
                      </div>
                    </div>
                  </AsShadcnCard>
                </section>

                <!-- RIGHT: preview col
                     宿主传了 chatConfig → 用 ChatIframePanel 承载 antd-react-chat
                     iframe（变量抽出为可填参数）；未传则保留旧的简单预览面板。 -->
                <section class="dr-preview-col">
                  <div v-if="agentDirty" class="dr-var-empty">请保存应用，以最新调用参数调试。</div>
                  <ChatIframePanel
                    v-else-if="chatConfig?.src"
                    :key="app?.userInputFormJson ?? app?.id"
                    class="hud-panel"
                    :src="chatConfig.src"
                    :params="chatConfig.params"
                    :context="chatConfig.context"
                    :title="chatConfig.title || '调试与预览'"
                    :session-key="chatConfig.sessionKey || `agent-${app?.id || 'draft'}`"
                    :variables="chatDebugVariables"
                    :closable="false"
                  />
                  <template v-else>
                    <div class="dr-preview-head">
                      <span class="dr-card-title">
                        <span class="dr-card-title-dot" />
                        调试与预览
                      </span>
                      <AsShadcnButton variant="ghost"
                        class="dr-icon-btn"
                        title="清空"
                        @click="previewMessages = []"
                      >
                        ↻
                      </AsShadcnButton>
                    </div>
                    <div class="dr-preview-scroll">
                      <div
                        v-if="previewMessages.length === 0"
                        class="dr-preview-empty"
                      >
                        发一条消息试试 —— 上面的编辑先「发布」后才会作用于预览。
                      </div>
                      <div
                        v-for="(m, i) in previewMessages"
                        :key="i"
                        class="dr-msg"
                        :class="`dr-msg-${m.role}`"
                      >
                        <div class="dr-msg-role">
                          {{ m.role === 'user' ? '你' : '助手' }}
                        </div>
                        <div
                          class="dr-msg-body"
                          :class="{ 'dr-msg-failed': m.failed }"
                        >
                          {{ m.content || (m.role === 'assistant' ? '…' : '') }}
                        </div>
                      </div>
                    </div>
                    <div class="dr-preview-composer">
                      <AsShadcnInput
                        v-model="previewInput"
                        class="dr-input"
                        placeholder="和 Bot 聊天"
                        :disabled="previewSending"
                        @keydown.enter.prevent="sendPreview"
                      />
                      <AsShadcnButton variant="ghost"
                        class="dr-send-btn"
                        :disabled="previewSending || !previewInput.trim()"
                        @click="sendPreview"
                      >
                        ▶
                      </AsShadcnButton>
                    </div>
                  </template>
                </section>
              </div>
            </div>

            <!-- 访问 API — Dify-parity docs page with API-key management. -->
            <div v-else-if="nav === 'api'" class="dr-api-slot">
              <AgentApiDocs
                :key="app?.id"
                :base-url="sdkBaseUrl"
                :model="apiModel"
                :server-status="apiStatus"
                :ready="apiReady"
                :endpoints="apiEndpoints"
                :app-id="app?.id"
                :api="api"
              >
                <template #access>
                  <AsShadcnBoolean appearance="switch" aria-label="启用应用 API" :model-value="apiEnabled"
                    :disabled="!api.updateApiAccess || apiSaving" @update:model-value="updateApiAccess" />
                </template>
              </AgentApiDocs>
            </div>

            <!-- 日志与标注 — built-in panel wired to props.api. Host can
                 override via the `#logs` slot for full customisation. -->
            <div v-else-if="nav === 'logs'" class="dr-logs-slot">
              <slot name="logs" :app="app">
                <LogAnnotationPanel :app="app" :api="api" />
              </slot>
            </div>

            <!-- 监测 — built-in panel wired to props.api. Host can override
                 via the `#monitor` slot. -->
            <div v-else-if="nav === 'monitor'" class="dr-monitor-slot">
              <slot name="monitor" :app="app">
                <MonitorPanel :app="app" :api="api" />
              </slot>
            </div>
            <div v-else-if="nav === 'permissions'" class="dr-permissions-slot">
              <AppPermissionsModal v-if="app && permissionsApi" :open="open" presentation="inline"
                :app-id="app.id" :app-name="app.name" :tenant-id="app.tenantId" :api="permissionsApi"
                @saved="emit('permissions-saved')" />
              <p v-else class="dr-permissions-empty">请接入权限接口后配置数据权限。</p>
            </div>
          </main>
        </div>

        <!-- Variable editor — mirrors the StartNode input-variable modal in
             the flow designer so the two surfaces feel identical. -->
        <InvocationSettings v-if="app?.mode === 'agent'" ref="agentEditor" agent @apply="applyAgentInputs" />
        <VariableEditorModal v-else
          ref="variableEditorRef"
          @submit="onVariableSubmit"
        />

        <!-- 调试浮层：浮在抽屉右上，无蒙版 —— 下面的画布/表单仍可交互。
             顶部 header 可拖动（避开按钮/输入/iframe），位置写入 localStorage。
             变量清单：flow 模式从 designerRef 的 START 节点抽；非 flow 走
             variables 列表（当前不会走这个分支，保留兼容）。 -->
        <!-- Keep debug content inside the modal sheet so its focus trap and
             pointer-event boundary include the panel and its iframe. -->
          <transition name="dr-debug-pop">
            <div
            v-if="debugPanelOpen && (isWorkflowMode || chatConfig?.src)"
            class="dr-debug-panel"
            :class="{
              'dr-debug-panel-dragging': debugDragging,
              'dr-debug-panel-chatflow': app?.mode === 'chatflow',
              'dr-debug-panel-expanded': app?.mode === 'chatflow' && chatflowTraceExpanded,
            }"
            :style="
              debugPos
                ? { left: debugPos.left + 'px', top: debugPos.top + 'px' }
                : undefined
            "
            @pointerdown="onDebugPanelPointerDown"
            @pointermove="onDebugPanelPointerMove"
            @pointerup="onDebugPanelPointerUp"
            @pointercancel="onDebugPanelPointerUp"
          >
            <WorkflowDebugPanel
              :app-id="app?.id"
              v-if="isWorkflowMode"
              :key="debugSessionSuffix"
              class="hud-panel"
              :graph="workflowDebugGraph"
              :variables="flowDebugVariables"
              :execute-workflow="api.runWorkflowGraph"
              :execute-workflow-stream="api.runWorkflowGraphStream"
              :title="`调试：${app?.name || '工作流'}`"
              @close="closeDebug"
            />
            <template v-else>
              <AsShadcnButton variant="ghost"
                v-if="app?.mode === 'chatflow'"
                type="button"
                class="dr-chatflow-expand"
                :title="chatflowTraceExpanded ? '收起执行过程' : '展开执行过程'"
                :aria-label="chatflowTraceExpanded ? '收起执行过程' : '展开执行过程'"
                @pointerdown.stop
                @click.stop="toggleChatflowTrace"
              >{{ chatflowTraceExpanded ? '▶' : '◀' }}</AsShadcnButton>
              <div v-if="app?.mode === 'chatflow'" class="dr-chatflow-layout">
                <ChatflowExecutionTrace
                  v-show="chatflowTraceExpanded"
                  ref="chatflowTraceRef"
                  class="dr-chatflow-trace"
                  :graph="workflowDebugGraph"
                />
                <ChatIframePanel
                  :key="debugSessionSuffix"
                  class="hud-panel"
                  :src="chatConfig?.src || '/chat/'"
                  :params="chatConfig?.params"
                  :context="chatConfig?.context"
                  :title="chatConfig?.title || `调试：${app?.name || ''}`"
                  :session-key="chatConfig?.sessionKey || `chatflow-${app?.id || 'draft'}-${debugSessionSuffix}`"
                  :variables="flowDebugVariables"
                  @event="onChatflowEvent"
                  @close="closeDebug"
                />
              </div>
              <ChatIframePanel
                v-else
                :key="debugSessionSuffix"
                class="hud-panel"
                :src="chatConfig?.src || '/chat/'"
                :params="chatConfig?.params"
                :context="chatConfig?.context"
                :title="chatConfig?.title || `调试：${app?.name || ''}`"
                :session-key="chatConfig?.sessionKey || `${app?.mode || 'app'}-${app?.id || 'draft'}-${debugSessionSuffix}`"
                :variables="chatDebugVariables"
                @close="closeDebug"
              />
            </template>
            </div>
          </transition>
      </div>
  </Drawer>
</template>

<style scoped>
.dr-permissions-slot { flex: 1; min-height: 0; overflow: auto; }
.dr-permissions-empty { padding: 28px; }
/* ==== Mask + panel (full-screen) ==== */
.dr-mask {
  position: fixed;
  inset: 0;
  z-index: 1050;
  background: var(--background);
  animation: dr-fade-in 0.14s ease-out;
}
.dr-panel {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--muted);
  overflow: hidden;
}
:global(.dr-app-drawer) {
  max-width: 100vw;
}
/* Keep header popovers above the canvas, but leave the body without a stacking
 * context so its fixed debug panel can also rise above the header. */
:global(.dr-app-drawer [data-slot='sheet-header']) {
  position: relative;
  z-index: 2;
  overflow: visible;
}
:global(.dr-app-drawer [data-slot='sheet-header'] + div) {
  position: relative;
}
@keyframes dr-fade-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

/* ==== Top header ==== */
.dr-header {
  flex: none;
  height: 52px;
  display: flex;
  align-items: center;
  padding: 0 20px;
  background: var(--background);
  border-bottom: 1px solid var(--border);
  gap: 16px;
}
.dr-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.dr-icon-sm {
  width: 28px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 6px;
  font-size: 15px;
  flex-shrink: 0;
}
.dr-title-inline {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.dr-title {
  font-size: 15px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  font-weight: 600;
  color: var(--foreground);
}
.dr-mode-badge {
  padding: 1px 6px;
  font-size: 10px;
  font-weight: 500;
  color: var(--foreground);
  background: color-mix(in srgb, var(--primary) 12%, var(--card));
  border-radius: 4px;
  letter-spacing: 0.05em;
}

/* ----- Info-card brand popover — anchored to the left-rail info card,
 * pops out to the right so the 380px panel doesn't clip the 224px rail. ----- */
/* Panel container — soft floating card with a slight gradient wash and a
 * more generous shadow so it visually separates from the drawer chrome. */
.dr-brand-panel { display: flex; flex-direction: column; gap: 12px; text-align: left; }

/* Panel header ─ app icon + name + mode chip */
.dr-bp-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 2px 2px 12px;
  border-bottom: 1px solid var(--as-border-secondary, #e5e7eb);
}
.dr-bp-icon {
  width: 40px;
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 10px;
  font-size: 22px;
  flex-shrink: 0;
  box-shadow: inset 0 0 0 1px rgba(15, 23, 42, 0.04);
}
.dr-bp-title-wrap {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.dr-bp-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--as-text, #0f172a);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  line-height: 1.2;
}
.dr-bp-mode {
  align-self: flex-start;
  padding: 1px 7px;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--as-primary, var(--primary));
  background: color-mix(in srgb, var(--as-primary, #1677ff) 10%, var(--as-bg, #fff));
  border-radius: 4px;
  line-height: 1.5;
}

/* Compact quick actions with consistent outline icons. */
.dr-bp-actions {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 4px;
}
.dr-bp-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 0;
  padding: 8px 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--as-text-secondary, #475569);
  font: inherit;
  font-size: 11px;
  line-height: 18px;
  white-space: nowrap;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease;
}
.dr-bp-action:hover {
  background: color-mix(in srgb, var(--as-primary, #1677ff) 8%, var(--as-bg, #fff));
  color: var(--as-primary, #1677ff);
}
.dr-bp-action-icon {
  display: inline-flex;
  flex-shrink: 0;
  font-size: 14px;
  color: inherit;
}

/* Section cards — each channel (Web App / API / MCP) sits in its own
 * light-tinted card with a status chip + toggle in the head row. */
.dr-bp-section {
  padding: 12px;
  background: var(--as-bg-layout, #fafbfc);
  border: 1px solid var(--as-border-secondary, #e5e7eb);
  border-radius: 10px;
  transition:
    background 0.15s ease,
    border-color 0.15s ease;
}
.dr-bp-section:hover {
  background: var(--as-bg-layout, #f8fafc);
  border-color: var(--as-border, #d9d9d9);
}
.dr-bp-section-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.dr-bp-section-icon {
  width: 24px;
  height: 24px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 6px;
  font-size: 12px;
  flex-shrink: 0;
}
.dr-bp-section-icon-web {
  background: color-mix(in srgb, var(--as-primary, #1677ff) 12%, var(--as-bg, #fff));
  color: var(--as-primary, #1d4ed8);
}
.dr-bp-section-icon-api {
  background: color-mix(in srgb, var(--as-primary, #1677ff) 14%, var(--as-bg, #fff));
  color: var(--as-primary, var(--primary));
}
.dr-bp-section-icon-mcp {
  background: color-mix(in srgb, var(--as-warning, #f59e0b) 14%, var(--as-bg, #fff));
  color: var(--as-text, #c2410c);
}
.dr-bp-section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--as-text, #0f172a);
}
.dr-bp-status {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  margin-left: 2px;
  padding: 1px 8px;
  font-size: 10px;
  font-weight: 500;
  color: var(--as-text-secondary, #64748b);
  background: var(--as-bg-layout, #f1f5f9);
  border-radius: 999px;
}
.dr-bp-status.on {
  color: var(--as-success, #15803d);
  background: color-mix(in srgb, var(--as-success, #10b981) 12%, var(--as-bg, #fff));
}
.dr-bp-switch {
  position: relative;
  margin-left: auto;
  width: 32px;
  height: 18px;
  cursor: pointer;
  flex-shrink: 0;
}
.dr-bp-switch input {
  position: absolute;
  opacity: 0;
  inset: 0;
  cursor: pointer;
  z-index: 1;
}

/* URL row — reads as an input field with trailing icon buttons */
.dr-bp-section-label {
  margin-bottom: 6px;
  font-size: 11px;
  font-weight: 500;
  color: var(--as-text-secondary, #64748b);
}
.dr-bp-url-row {
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 5px 6px 5px 10px;
  background: var(--as-bg, #fff);
  border: 1px solid var(--as-border, #e5e7eb);
  border-radius: 8px;
  margin-bottom: 10px;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.dr-bp-url-row:hover {
  border-color: color-mix(in srgb, var(--as-primary, #1677ff) 45%, var(--as-border));
  box-shadow: 0 0 0 3px rgba(99, 102, 241, 0.06);
}
.dr-bp-url {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: var(--as-text, #0f172a);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dr-bp-url-muted {
  color: var(--as-text-secondary, #94a3b8);
  letter-spacing: 0.05em;
}
.dr-bp-icon-btn {
  width: 24px;
  height: 24px;
  border: none;
  background: transparent;
  border-radius: 6px;
  color: var(--as-text-secondary, #94a3b8);
  font-size: 12px;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  transition: background 0.15s ease, color 0.15s ease;
}
.dr-bp-icon-btn:hover {
  background: color-mix(in srgb, var(--as-primary, #1677ff) 10%, var(--as-bg, #fff));
  color: var(--as-primary, var(--primary));
}

/* Link pills — rounded chip style, so they visually group as related
 * shortcuts rather than dissolve into flat text buttons. */
.dr-bp-links {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.dr-bp-link {
  padding: 4px 10px;
  border: 1px solid var(--as-border, #e5e7eb);
  background: var(--background);
  border-radius: 999px;
  color: var(--as-text-secondary, #475569);
  font-size: 11px;
  font-weight: 500;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  transition:
    background 0.15s ease,
    border-color 0.15s ease,
    color 0.15s ease;
}
.dr-bp-link:hover {
  background: color-mix(in srgb, var(--as-primary, #1677ff) 10%, var(--as-bg, #fff));
  border-color: color-mix(in srgb, var(--as-primary, #1677ff) 45%, var(--as-border));
  color: var(--as-primary, var(--primary));
}

.dr-brand-panel :is(button, input):focus-visible {
  outline: 2px solid var(--as-primary, #1677ff);
  outline-offset: 2px;
}

/* Right-aligned wrapper for the model picker + action buttons. Grouping them
 * under a single margin-left: auto keeps both flush right — two separate auto
 * margins would split the flex free space and push the picker to the middle.
 * Works uniformly whether or not the picker is rendered. */
.dr-header-right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 12px;
}
.dr-header-model {
  display: flex;
  align-items: center;
  min-width: 260px;
  max-width: 320px;
}
/* The picker's default trigger is a full-width block; keep it compact enough
 * to sit next to the 发布 / 关闭 buttons without pushing the app title around. */
.dr-header-model :deep(.ph-mp-trigger) {
  width: 100%;
  min-height: 36px;
  padding: 4px 10px;
}
.dr-actions {
  display: flex;
  gap: 8px;
}
.dr-btn {
  height: 32px;
  padding: 0 14px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
  line-height: 1;
  border: 1px solid transparent;
  border-radius: 8px;
  cursor: pointer;
  transition:
    background 0.15s ease,
    border-color 0.15s ease,
    color 0.15s ease,
    box-shadow 0.15s ease,
    opacity 0.15s ease;
}
.dr-btn:focus-visible {
  outline: none;
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 25%, transparent);
}
.dr-btn-icon {
  font-size: 13px;
  line-height: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
/* 调试 button — bug icon uses success-green so it reads as "run/test",
   even when the surrounding secondary button is muted. */
.dr-btn-icon-debug {
  color: #16a34a;
}
.dr-btn:disabled .dr-btn-icon-debug {
  color: var(--muted-foreground);
}
.dr-btn-icon-x {
  font-size: 12px;
  color: var(--muted-foreground);
  transition: color 0.15s ease;
}

/* 发布 — primary gradient CTA */
.dr-btn-primary {
  background: linear-gradient(135deg, var(--primary) 0%, var(--primary) 100%);
  color: var(--primary-foreground);
  box-shadow:
    0 1px 2px color-mix(in srgb, var(--primary) 24%, transparent),
    0 1px 1px rgba(15, 23, 42, 0.06);
}
.dr-btn-primary:hover:not(:disabled) {
  box-shadow:
    0 3px 8px color-mix(in srgb, var(--primary) 32%, transparent),
    0 1px 2px rgba(15, 23, 42, 0.08);
  transform: translateY(-0.5px);
}
.dr-btn-primary:disabled {
  background: #cbd5e1;
  box-shadow: none;
  cursor: not-allowed;
}

/* 保存 — outlined button, hover picks up an indigo hint to echo the CTA */
.dr-btn-secondary {
  background: var(--background);
  color: var(--foreground);
  border-color: var(--border);
}
.dr-btn-secondary:hover:not(:disabled) {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  border-color: color-mix(in srgb, var(--primary) 30%, var(--border));
  color: var(--primary);
}
.dr-btn-secondary:active:not(:disabled) {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
}
.dr-btn-secondary:disabled {
  color: var(--muted-foreground);
  background: var(--muted);
  cursor: not-allowed;
}
/* 「调试」按钮打开中 —— 用轻微填充 + 边框色标记正在活动 */
.dr-btn-active {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  border-color: color-mix(in srgb, var(--primary) 30%, var(--border));
  color: var(--primary);
}

/* 调试浮层：浮在抽屉右上，无蒙版，下面内容仍可点/滚 */
.dr-debug-panel {
  position: fixed; /* 用 fixed 让坐标以视口为准，跨 iframe / scroll 都稳定 */
  top: 80px;
  right: 24px;
  /* 在抽屉内部覆盖标题栏，随抽屉一起参与全局层级排序。 */
  z-index: 1300;
  width: min(460px, 92vw); /* 与 ChatIframePanel 一致；展开执行过程时才加倍 */
  height: 86vh;
  max-height: calc(100vh - 96px);
  box-shadow:
    0 20px 50px rgba(15, 23, 42, 0.24),
    0 4px 12px rgba(15, 23, 42, 0.1);
  border-radius: 12px;
  overflow: hidden;
  touch-action: none; /* 阻止移动端手势卷动，让 pointermove 走拖动 */
}
.dr-debug-panel-chatflow {
  width: min(460px, 92vw);
  overflow: visible;
  transition: width 0.22s cubic-bezier(0.16, 1, 0.3, 1);
}
.dr-debug-panel-chatflow.dr-debug-panel-expanded { width: min(920px, 92vw); }
.dr-chatflow-layout{display:grid;grid-template-columns:1fr;width:100%;height:100%;gap:10px}
.dr-debug-panel-expanded .dr-chatflow-layout{grid-template-columns:minmax(0,1fr) minmax(0,1fr)}
.dr-chatflow-trace{min-width:0}
.dr-chatflow-expand{position:absolute;z-index:4;left:-22px;top:50%;display:grid;place-items:center;width:24px;height:48px;padding:0;transform:translateY(-50%);border: 1px solid #c7d2fe;border-right: 0;border-radius:9px 0 0 9px;background: var(--background);color: var(--primary);box-shadow:-4px 3px 10px rgb(15 23 42/.12);cursor:pointer;font-size:11px}
.dr-chatflow-expand:hover{background: color-mix(in srgb, var(--primary) 10%, var(--background));color: #3730a3}
/* 用了 left/top 内联样式时，覆盖默认的 right 定位 */
.dr-debug-panel[style*='left'] {
  right: auto;
}
/* 顶部 header 区（第一屏 46px）呈 grab 光标，提示可拖 */
.dr-debug-panel::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 46px;
  cursor: grab;
  pointer-events: none; /* 只做视觉提示，事件仍由子元素接收 */
}
.dr-debug-panel-dragging {
  user-select: none;
  transition: none !important;
}
.dr-debug-panel-dragging::before {
  cursor: grabbing;
}

.dr-debug-pop-enter-active,
.dr-debug-pop-leave-active {
  transition:
    transform 0.2s cubic-bezier(0.16, 1, 0.3, 1),
    opacity 0.2s ease;
  transform-origin: top right;
}
.dr-debug-pop-enter-from,
.dr-debug-pop-leave-to {
  opacity: 0;
  transform: translateY(-8px) scale(0.98);
}

/* 关闭 — ghost button, quiet by default */
.dr-btn-ghost {
  background: transparent;
  color: var(--muted-foreground);
}
.dr-btn-ghost:hover {
  background: var(--muted);
  color: var(--foreground);
}
.dr-btn-ghost:hover .dr-btn-icon-x {
  color: var(--foreground);
}
.dr-btn-ghost:active {
  background: var(--muted);
}

/* ==== Publish split-button + dropdown menu (Dify parity) ==== */
.dr-publish-wrap {
  position: relative;
  display: inline-flex;
}
.dr-publish-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding-right: 10px;
}
.dr-publish-caret {
  font-size: 10px;
  opacity: 0.85;
  transition: transform 0.15s ease;
  display: inline-block;
}
.dr-publish-btn-open .dr-publish-caret {
  transform: rotate(180deg);
}
/* Keep positioning off the HUD surface: theme rules set hud-panel to relative. */
.dr-publish-popover {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 20;
  width: 280px;
  max-width: calc(100vw - 32px);
}
.dr-publish-menu {
  max-height: calc(100dvh - 80px);
  overflow-y: auto;
  padding: 12px;
  background: var(--background);
  border: 1px solid var(--border);
  border-radius: 12px;
  box-shadow:
    0 12px 40px rgba(15, 23, 42, 0.12),
    0 2px 6px rgba(15, 23, 42, 0.06);
  display: flex;
  flex-direction: column;
  gap: 6px;
  animation: dr-publish-in 0.12s ease-out;
}
@keyframes dr-publish-in {
  from {
    opacity: 0;
    transform: translateY(-4px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
.dr-publish-head {
  padding: 4px 6px 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.dr-publish-head-title {
  font-size: 11px;
  font-weight: 500;
  color: var(--muted-foreground);
  letter-spacing: 0.02em;
}
.dr-publish-head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.dr-publish-head-time {
  font-size: 13px;
  color: var(--foreground);
}
.dr-publish-restore {
  padding: 3px 10px;
  font-size: 12px;
  color: var(--primary);
  background: var(--background);
  border: 1px solid color-mix(in srgb, var(--primary) 30%, var(--border));
  border-radius: 6px;
  cursor: pointer;
  transition: background 0.15s;
}
.dr-publish-restore:hover {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
}
.dr-publish-primary {
  margin-top: 2px;
  padding: 9px 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
  font-weight: 500;
  color: var(--primary-foreground);
  background: linear-gradient(135deg, var(--primary) 0%, var(--primary) 100%);
  border: none;
  border-radius: 8px;
  cursor: pointer;
  transition: opacity 0.15s;
}
.dr-publish-primary:hover:not(:disabled) {
  opacity: 0.92;
}
.dr-publish-primary:disabled {
  background: #cbd5e1;
  cursor: not-allowed;
}
.dr-publish-shortcut {
  display: inline-flex;
  align-items: center;
  gap: 3px;
}
.dr-publish-shortcut kbd {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-family: inherit;
  font-size: 10px;
  font-weight: 500;
  color: color-mix(in srgb, var(--primary) 10%, var(--background));
  background: rgba(255, 255, 255, 0.18);
  border-radius: 4px;
}
.dr-publish-divider {
  height: 1px;
  margin: 4px 0;
  background: var(--muted);
}
.dr-publish-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  font-size: 13px;
  color: var(--foreground);
  background: transparent;
  border: none;
  border-radius: 8px;
  cursor: pointer;
  text-align: left;
  transition: background 0.12s;
}
.dr-publish-item:hover {
  background: var(--muted);
}
.dr-publish-item-icon {
  width: 18px;
  color: var(--muted-foreground);
  font-size: 15px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.dr-publish-primary-main {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.dr-publish-primary-icon {
  font-size: 14px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.dr-publish-item-label {
  flex: 1;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dr-publish-item-arrow {
  color: #cbd5e1;
  font-size: 12px;
  flex-shrink: 0;
}
.dr-publish-item:hover .dr-publish-item-arrow {
  color: var(--muted-foreground);
}

/* ==== Body: left rail + main ==== */
.dr-body {
  flex: 1;
  min-height: 0;
  display: flex;
  overflow: hidden;
}

/* -- Left rail -- */
.dr-rail {
  width: 224px;
  flex-shrink: 0;
  background: var(--background);
  border-right: 1px solid var(--border);
  display: flex;
  flex-direction: column;
  transition: width 0.25s ease;
  /* Note: rail must allow visible overflow so the info-card popover can
   * escape to the right; the nav section owns its own overflow-y scroll. */
  overflow: visible;
}
.dr-rail-collapsed {
  width: 72px;
}
.dr-info-card {
  position: relative;
  background: var(--card);
  box-shadow: none;
  margin: 10px 10px 4px;
  padding: 16px 14px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  border: 1px solid transparent;
  border-radius: 10px;
  transition:
    background 0.15s ease,
    border-color 0.15s ease,
    box-shadow 0.15s ease;
}
.dr-info-card:hover {
  background: var(--muted);
  border-color: var(--border);
}
.dr-info-card:focus-within .dr-info-trigger,
.dr-info-card:hover .dr-info-trigger {
  opacity: 1;
}
.dr-info-card-active {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  border-color: color-mix(in srgb, var(--primary) 30%, var(--border));
  box-shadow: 0 1px 2px color-mix(in srgb, var(--primary) 8%, transparent);
}
.dr-info-card-active .dr-info-trigger {
  opacity: 1;
  color: var(--primary);
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
}
.dr-info-trigger {
  position: absolute;
  top: 8px;
  right: 8px;
  width: 22px;
  height: 22px;
  padding: 0;
  border: none;
  background: transparent;
  border-radius: 6px;
  color: var(--muted-foreground);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  opacity: 0;
  transition:
    background 0.15s ease,
    color 0.15s ease,
    opacity 0.15s ease;
  z-index: 2;
}
.dr-info-trigger:hover {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  color: var(--primary);
}
.dr-info-trigger-open {
  opacity: 1;
}
.dr-rail-collapsed .dr-info-card {
  margin: 10px 6px 4px;
  padding: 12px 8px;
}
.dr-rail-collapsed .dr-info-trigger {
  display: none;
}
.dr-info-avatar {
  width: 48px;
  height: 48px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 13px;
  font-size: 24px;
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  color: var(--primary);
}
.dr-info-body {
  width: 100%;
  text-align: center;
}
.dr-info-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--foreground);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dr-info-desc {
  margin-top: 4px;
  font-size: 12px;
  color: var(--muted-foreground);
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.dr-info-meta {
  margin-top: 9px;
  font-size: 12px;
  color: var(--muted-foreground);
}
.dr-info-tags {
  margin-top: 9px;
  display: flex;
  justify-content: center;
  gap: 4px;
  flex-wrap: wrap;
}
.dr-tag {
  max-width: 100%;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  padding: 2px 8px;
  font-size: 12px;
  border-radius: 6px;
}
.dr-tag-live {
  color: color-mix(in srgb, #16bf8b 54%, var(--foreground));
  background: color-mix(in srgb, #16bf8b 12%, var(--card));
}
.dr-tag-ver {
  color: var(--as-highlight);
  background: color-mix(in srgb, currentColor 10%, var(--card));
}
.dr-info-collapsed-dot {
  width: 6px;
  height: 6px;
  background: #22c55e;
  border-radius: 50%;
  animation: dr-pulse 1.6s ease-in-out infinite;
}
@keyframes dr-pulse {
  0%,
  100% {
    opacity: 0.6;
  }
  50% {
    opacity: 1;
  }
}

.dr-nav {
  flex: 1;
  padding: 10px 8px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  overflow-y: auto;
}
.dr-nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  border: none;
  background: transparent;
  border-radius: 8px;
  font-size: 13px;
  color: var(--muted-foreground);
  cursor: pointer;
  text-align: left;
  transition: background 0.15s;
}
.dr-nav-item:hover {
  background: var(--muted);
}
.dr-nav-item.on {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  color: var(--primary);
  border: 1px solid color-mix(in srgb, var(--primary) 30%, var(--border));
  font-weight: 500;
}
.dr-nav-icon {
  font-size: 16px;
  width: 18px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: inherit;
}
.dr-rail-collapsed .dr-nav-item {
  justify-content: center;
  padding: 8px;
}

.dr-rail-collapse {
  flex: none;
  padding: 8px;
  border: none;
  background: var(--muted);
  border-top: 1px solid var(--border);
  color: var(--muted-foreground);
  font-size: 14px;
  cursor: pointer;
}
.dr-rail-collapse:hover {
  background: var(--muted);
  color: var(--foreground);
}

/* -- Main content -- */
.dr-main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  background: var(--muted);
  display: flex;
  flex-direction: column;
}

/* ==== Orchestrate pane ==== */
.dr-orch {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}
.dr-flow-slot {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  /* VueFlow needs an *explicit* size on its container or it renders empty —
     make this a flex container so the slotted FlowDesigner's height:100% has
     a resolved height context. */
  display: flex;
  flex-direction: column;
}
.dr-flow-slot > * {
  flex: 1;
  min-height: 0;
}
.dr-logs-slot {
  flex: 1;
  min-height: 0;
  overflow: auto;
  display: flex;
  flex-direction: column;
}
.dr-logs-slot > * {
  flex: 1;
  min-height: 0;
}
.dr-monitor-slot {
  flex: 1;
  min-height: 0;
  overflow: auto;
  display: flex;
  flex-direction: column;
}
.dr-monitor-slot > * {
  flex: 1;
  min-height: 0;
}
.dr-api-slot {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--background);
}
.dr-api-slot > * {
  flex: 1;
  min-height: 0;
}
.dr-chat-split {
  flex: 1;
  min-height: 0;
  display: flex;
  gap: 16px;
  padding: 16px;
  overflow: hidden;
}
.dr-config-col {
  flex: 1;
  min-width: 0;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-right: 4px;
}
.dr-preview-col {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--background);
  border: 1px solid var(--border);
  border-radius: 10px;
  overflow: hidden;
}

/* ==== Config cards ==== */
.dr-card {
  background: var(--card);
  box-shadow: none;
  flex: none;
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 14px 16px;
}
.dr-card-inline {
  padding: 10px 16px;
}
.dr-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}
.dr-card-head-inline {
  margin-bottom: 0;
}
.dr-card-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  font-weight: 600;
  color: var(--foreground);
}
.dr-card-title-dot {
  width: 3px;
  height: 14px;
  background: var(--as-highlight);
  border-radius: 2px;
}
.dr-card-actions {
  display: flex;
  gap: 6px;
  align-items: center;
}
.dr-card-empty {
  font-size: 12px;
  color: var(--muted-foreground);
  padding: 6px 0;
}
.dr-card-empty code {
  padding: 1px 4px;
  background: var(--muted);
  color: var(--primary);
  border-radius: 3px;
  font-size: 11px;
}
.dr-link-btn {
  padding: 2px 8px;
  font-size: 12px;
  color: var(--primary);
  background: transparent;
  border: none;
  cursor: pointer;
  border-radius: 4px;
}
.dr-link-btn:hover {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
}
.dr-link-btn-solid {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  width: 24px;
  height: 24px;
  padding: 0;
  color: var(--primary-foreground);
  background: linear-gradient(135deg, var(--primary) 0%, var(--primary) 100%);
  border-radius: 6px;
  box-shadow: 0 1px 2px color-mix(in srgb, var(--primary) 24%, transparent);
  transition:
    box-shadow 0.15s ease,
    transform 0.15s ease;
}
.dr-link-btn-solid:hover {
  background: linear-gradient(135deg, var(--primary) 0%, var(--primary) 100%);
  box-shadow: 0 2px 6px color-mix(in srgb, var(--primary) 32%, transparent);
  transform: translateY(-0.5px);
}
.dr-link-muted {
  color: var(--muted-foreground);
}
.dr-link-muted:hover {
  background: var(--muted);
}

.dr-prompt-textarea {
  width: 100%;
  padding: 10px 12px;
  font-size: 13px;
  border: 1.5px solid var(--primary);
  border-radius: 8px;
  background: var(--background);
  color: var(--foreground);
  font-family: inherit;
  resize: vertical;
  min-height: 140px;
  line-height: 1.6;
}
.dr-prompt-textarea:focus {
  outline: none;
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 15%, transparent);
}

.dr-input {
  padding: 6px 10px;
  font-size: 12px;
  border: 1px solid var(--border);
  border-radius: 6px;
  background: var(--background);
  color: var(--foreground);
}
.dr-input:focus {
  outline: none;
  border-color: var(--primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 15%, transparent);
}
.dr-input-sm {
  padding: 4px 8px;
  font-size: 12px;
}

/* Variable card list — mirrors the flow designer's StartNode input-variable
 * rows so the two surfaces feel identical. Empty state + item rows. */
.dr-var-empty {
  padding: 12px;
  text-align: center;
  font-size: 12px;
  color: var(--muted-foreground);
  background: var(--muted);
  border: 1px dashed var(--border);
  border-radius: 8px;
  line-height: 1.6;
}
.dr-var-empty code {
  padding: 1px 5px;
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  color: var(--primary);
  border-radius: 4px;
  font-size: 11px;
}
.dr-var-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.dr-var-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 12px;
  background: var(--background);
  border: 1px solid var(--border);
  border-radius: 8px;
  transition:
    background 0.15s,
    border-color 0.15s;
}
.dr-var-item:hover {
  background: var(--muted);
  border-color: #c7d2fe;
}
.dr-var-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex: 1;
}
.dr-var-icon {
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  color: var(--primary);
  border-radius: 6px;
  font-size: 13px;
  flex-shrink: 0;
}
.dr-var-meta {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.dr-var-label {
  font-size: 12px;
  font-weight: 500;
  color: var(--foreground);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dr-var-name {
  font-size: 11px;
  color: var(--muted-foreground);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dr-var-right {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}
.dr-var-tag {
  padding: 1px 6px;
  font-size: 10px;
  color: var(--foreground);
  background: color-mix(in srgb, var(--primary) 12%, var(--card));
  border-radius: 4px;
  white-space: nowrap;
}
.dr-var-tag-warn {
  color: #b45309;
  background: #fef3c7;
}
.dr-icon-btn-danger:hover {
  color: #dc2626;
  background: #fee2e2;
}

.dr-chip-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.dr-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  font-size: 12px;
  background: var(--muted);
  border: 1px solid transparent;
  border-radius: 999px;
  cursor: pointer;
  color: var(--foreground);
}
.dr-chip.on {
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  border-color: var(--primary);
  color: var(--primary);
}
.dr-chip input {
  display: none;
}

/* Selected-dataset list (Dify parity — rows of icon + name + badges + ✕) */
.dr-ds-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.dr-ds-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  background: var(--background);
  border: 1px solid var(--border);
  border-radius: 8px;
  transition: border-color 0.15s;
}
.dr-ds-row:hover {
  border-color: #c7d2fe;
}
.dr-ds-row-icon {
  width: 24px;
  height: 24px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: color-mix(in srgb, var(--primary) 10%, var(--background));
  color: var(--primary);
  border-radius: 6px;
  font-size: 13px;
  flex-shrink: 0;
}
.dr-ds-row-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  color: var(--foreground);
  font-weight: 500;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dr-ds-row-tags {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}
.dr-ds-tag {
  padding: 1px 6px;
  font-size: 10px;
  color: var(--foreground);
  background: color-mix(in srgb, var(--primary) 12%, var(--card));
  border-radius: 4px;
  white-space: nowrap;
}
.dr-ds-tag-muted {
  color: var(--muted-foreground);
  background: var(--muted);
}

.dr-inline-row {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--border);
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.dr-inline-label {
  font-size: 12px;
  font-weight: 500;
  color: var(--foreground);
}
.dr-mini-select {
  padding: 3px 8px;
  font-size: 11px;
  border: 1px solid var(--border);
  border-radius: 4px;
  background: var(--background);
  color: var(--muted-foreground);
}

/* ==== Switch (视觉) ==== */
.dr-switch {
  position: relative;
  display: inline-flex;
  align-items: center;
  cursor: pointer;
}
.dr-switch input {
  position: absolute;
  opacity: 0;
  width: 100%;
  height: 100%;
  cursor: pointer;
}

.dr-icon-btn {
  width: 24px;
  height: 24px;
  padding: 0;
  border: none;
  background: transparent;
  color: var(--muted-foreground);
  cursor: pointer;
  border-radius: 4px;
  font-size: 13px;
}
.dr-icon-btn:hover {
  background: var(--muted);
  color: var(--muted-foreground);
}

/* ==== Preview col ==== */
.dr-preview-head {
  padding: 12px 16px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-bottom: 1px solid var(--border);
}
.dr-preview-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.dr-preview-empty {
  margin: auto;
  text-align: center;
  font-size: 12px;
  color: var(--muted-foreground);
  line-height: 1.6;
}
.dr-msg {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.dr-msg-user {
  align-items: flex-end;
}
.dr-msg-role {
  font-size: 10px;
  color: var(--muted-foreground);
  padding: 0 4px;
}
.dr-msg-body {
  padding: 8px 12px;
  font-size: 13px;
  border-radius: 12px;
  max-width: 85%;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.55;
}
.dr-msg-user .dr-msg-body {
  background: var(--primary);
  color: #fff;
}
.dr-msg-assistant .dr-msg-body {
  background: var(--muted);
  color: var(--foreground);
}
.dr-msg-failed {
  background: #fef2f2 !important;
  color: #b91c1c !important;
}
.dr-preview-composer {
  padding: 12px 16px;
  border-top: 1px solid var(--border);
  display: flex;
  gap: 8px;
}
.dr-preview-composer .dr-input {
  flex: 1;
  padding: 8px 12px;
  font-size: 13px;
  border-radius: 999px;
}
.dr-send-btn {
  width: 36px;
  height: 36px;
  padding: 0;
  border: none;
  background: linear-gradient(135deg, var(--primary) 0%, var(--primary) 100%);
  color: var(--primary-foreground);
  border-radius: 50%;
  cursor: pointer;
  font-size: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.dr-send-btn:disabled {
  background: #cbd5e1;
  cursor: not-allowed;
}

/* ==== Plain content tabs (API / logs / monitor) ==== */
.dr-plain {
  padding: 32px 40px;
  overflow-y: auto;
}
.dr-plain-title {
  font-size: 18px;
  font-weight: 600;
  color: var(--foreground);
  margin-bottom: 12px;
}
.dr-plain-hint {
  margin-top: 8px;
  font-size: 13px;
  color: var(--muted-foreground);
  line-height: 1.7;
}
.dr-plain-hint code {
  padding: 1px 6px;
  background: var(--muted);
  color: var(--primary);
  border-radius: 4px;
  font-size: 12px;
}
.dr-code {
  margin-top: 10px;
  padding: 12px 14px;
  font-size: 12px;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  background: #0f172a;
  color: var(--muted-foreground);
  border-radius: 8px;
  overflow-x: auto;
  line-height: 1.6;
}

/* ==== Empty state (flow slot placeholder) ==== */
.dr-empty {
  margin: auto;
  text-align: center;
  padding: 40px;
  color: var(--muted-foreground);
}
.dr-empty-title {
  font-size: 14px;
  font-weight: 500;
  color: var(--muted-foreground);
  margin-bottom: 6px;
}
.dr-empty-hint {
  font-size: 12px;
  line-height: 1.6;
  color: var(--muted-foreground);
}
.dr-empty-hint code {
  padding: 1px 5px;
  background: var(--muted);
  border-radius: 4px;
  color: var(--primary);
  font-size: 11px;
}
.dr-history-mask { position: fixed; inset: 0; z-index: 1200; display: flex; justify-content: flex-end; background: rgba(15, 23, 42, 0.35); }
.dr-history-panel { width: min(460px, 92vw); height: 100%; padding: 20px; overflow-y: auto; background: var(--background); box-shadow: -8px 0 24px rgba(15, 23, 42, 0.15); }
.dr-history-header, .dr-history-item { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.dr-history-header { margin-bottom: 16px; font-size: 16px; }
.dr-history-close { border: 0; background: transparent; color: var(--muted-foreground); font-size: 24px; cursor: pointer; }
.dr-history-list { display: grid; gap: 10px; }
.dr-history-item { padding: 14px; border: 1px solid var(--border); border-radius: 10px; }
.dr-history-info { display: grid; min-width: 0; gap: 4px; }
.dr-history-info span, .dr-history-info p, .dr-history-empty { margin: 0; color: var(--muted-foreground); font-size: 12px; }
.dr-history-info p { overflow-wrap: anywhere; }
.dr-history-empty { padding: 40px 0; text-align: center; }
</style>

<style scoped>
.dr-nav-item { justify-content: flex-start; text-align: left; width: 100%; white-space: normal; color: var(--muted-foreground); }
.dr-nav-item.on {
  background: color-mix(in srgb, var(--as-highlight) 12%, var(--background));
  color: var(--as-highlight);
  border: 0;
}
@media (max-width: 900px) {
  .dr-chat-split { flex-direction: column; padding: 10px; overflow-y: auto; }
  .dr-config-col { flex: none; overflow: visible; padding: 0; }
  .dr-preview-col { flex: none; min-height: 460px; }
  .dr-header-model { min-width: 0; max-width: 200px; }
  .dr-mode-badge { display: none; }
}
@media (max-width: 680px) {
  :global(.dr-app-drawer [data-slot='sheet-header']) { flex-wrap: wrap; gap: 6px; padding: 10px 14px; }
  :global(.dr-app-drawer [data-slot='sheet-header'] > div) { min-width: 0; max-width: 100%; }
  .dr-header-right { flex-wrap: wrap; justify-content: space-between; width: 100%; gap: 6px; }
  .dr-actions { gap: 4px; }
  .dr-btn { padding-inline: 8px; gap: 4px; }
  .dr-rail-collapsed { width: 54px; }
  .dr-rail-collapsed .dr-info-card { margin-inline: 6px; padding-inline: 0; }
  .dr-rail-collapsed .dr-info-avatar { width: 34px; height: 34px; border-radius: 9px; }
}
@media (prefers-reduced-motion: reduce) {
  .dr-rail { transition: none; }
}
.dr-info-card-active { background: var(--card); border-color: var(--border); }
.dr-prompt-textarea { border-color: var(--input); }
.dr-prompt-textarea:focus { border-color: var(--ring); }
</style>
