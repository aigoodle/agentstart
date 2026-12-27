<script setup lang="ts">
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuSeparator, DropdownMenuTrigger } from '../../ui/shadcn/dropdown-menu';

import { Button as AsShadcnButton } from '../../ui/shadcn/button';

/**
 * AgentAppsPage — 一站式「应用列表」页面组件。
 *
 * 目标：宿主只需要 `<AgentAppsPage />` 就能获得完整的 Dify 风格应用管理页 ——
 * 列表 / 过滤 / 创建（类型选择器）/ 编辑（设计抽屉）/ 分享嵌入 / 发布 / 删除，
 * 全部内置。api-base 默认 `/api`（宿主代理前缀），/agent-start 命名空间由组件
 * 内部自动拼上。带鉴权的宿主用 :headers 注入 Authorization。
 *
 * 设计约束：
 *   - 组件只依赖 vue / vue-router / 内置 UI 基座 / @ant-design/icons-vue，
 *     以及本模块内的 AppDesignDrawer / CreateAppModal，绝不依赖 Vben 生态
 *     （@vben/*）；
 *   - 所有后端调用都走统一的 createAgentStartClient（props.apiBase 作为
 *     baseUrl，/agent-start 命名空间由 client 内部拼）—— 组件自身不再
 *     直接 fetch 或拼路径；
 *   - 导航（独立对话）通过 useRouter() 内部完成，捕获异常防止宿主没配对应
 *     路由时报错。
 */
import {
  computed,
  onBeforeUnmount,
  onDeactivated,
  onMounted,
  reactive,
  ref,
} from 'vue';
import { useRouter } from 'vue-router';

import {
  Blocks, Cpu, Ellipsis, LayoutGrid, List, MessagesSquare, Pencil, Plus,
  Repeat2, Search, Share2, ShieldCheck, Trash2, Workflow,
} from '@lucide/vue';
import AppGlyph from './AppGlyph.vue';
import {
  Button,
  Empty,
  Form,
  FormItem,
  Input,
  Card,
  message,
  Modal,
  Select,
  Skeleton,
  Spin,
  Textarea,
} from '../../ui';

import type { ChatIframeConfig } from '../../agent-flow/components/chat-iframe-types';

import {
  createAgentStartClient,
  readSseEvents,
  type AgentStartClient,
} from '../../client';
import { provideAgentStartClient } from '../../client/vue';
import {
  mergeAgentStartHeaders,
  type AgentStartHeaders,
  useAgentStartConfig,
} from '../../config';
import type { AppMode, WorkflowGraphLike } from '../adapters/types';
import type { AppStudioApi } from '../api';
import type { AgentEntity, AgentStrategy, AppType } from '../types';

import AppDesignDrawer from './AppDesignDrawer.vue';
import CreateAppModal from './CreateAppModal.vue';
import AppPermissionsModal from './AppPermissionsModal.vue';

const permissionsApp = ref<AgentEntity | null>(null);
const permissionsOpen = ref(false);
function openPermissions(app: AgentEntity) {
  permissionsApp.value = app;
  permissionsOpen.value = true;
}

// ---------------------------------------------------------------------------
// Shared shadcn DropdownMenu; keep only one application menu open.
const openMenuFor = ref<string | null>(null);
function closeCardMenu() {
  openMenuFor.value = null;
}

// ---------------------------------------------------------------------------
// Props
// ---------------------------------------------------------------------------
/**
 * Header 值可以是静态对象，也可以是同步/异步函数 —— 每次请求前都会重新
 * 求值，方便宿主接入自家 access-token store（token 轮换时无须重挂组件）。
 */
interface Props {
  /**
   * 宿主的代理前缀。默认 `/api`：与宿主 vite `/api` 代理约定一致，代理
   * 剥掉 `/api` 后剩下的路径就是后端。组件内部会自动拼上 spring-agent-web
   * 给控制器加的固定 `/agent-start` 命名空间 —— 那是本组件与后端的约定，
   * 宿主不用关心。所以最终请求 URL 是 `${apiBase}/agent-start/xxx`。
   *
   * 若宿主没走 `/api` 代理而是同源直连后端，传 `''`（空字符串），最终
   * 就是 `/agent-start/xxx`。
   */
  apiBase?: string;
  /**
   * 追加到每个请求上的 header。宿主用 vben 等业务框架时，把
   * `Authorization: Bearer xxx` 通过这里注入即可，不用改组件内部代码。
   *
   * 传函数就每次请求前重新求值 —— 推荐用于依赖 pinia store 的 token
   * （登录/退出时不用重挂组件）：
   *   :headers="() => ({ Authorization: `Bearer ${accessStore.accessToken}` })"
   *
   * 传对象就是静态 header —— 适合固定 API-key：
   *   :headers="{ 'X-Api-Key': 'xxx' }"
   */
  headers?: AgentStartHeaders;
  /** Preselect a catalog filter when opening a resource shortcut. */
  initialMode?: AppMode;
}

const props = defineProps<Props>();
const globalConfig = useAgentStartConfig();
const apiBase = computed(() => props.apiBase ?? globalConfig.apiBase ?? '/api');

// ---------------------------------------------------------------------------
// Backend client — every request goes through the unified
// createAgentStartClient. The component no longer concatenates
// `/agent-start` itself; the namespace lives in the client. The instance is
// cached per apiBase and rebuilt when the prop changes, so this component
// stays a true drop-in with zero shared state.
// ---------------------------------------------------------------------------
let cachedClient: AgentStartClient | null = null;
let cachedClientKey = '';

function client(): AgentStartClient {
  if (!cachedClient || cachedClientKey !== apiBase.value) {
    cachedClientKey = apiBase.value;
    cachedClient = createAgentStartClient({
      baseUrl: apiBase.value,
      headers: () =>
        mergeAgentStartHeaders(globalConfig.headers, props.headers),
    });
  }
  return cachedClient;
}

// FlowDesigner and its deeply nested node panels share the same authenticated
// client. Without this provide, those panels can only see global plugin headers
// and lose the headers passed directly to AgentAppsPage.
provideAgentStartClient(client());

// ---- CreateAgent / UpdateAgent request shape (mirrors #/api/agent) ----
interface CreateAgentRequestFull {
  userInputForm?: Record<string, unknown>;
  tenantId?: string;
  appCode?: string;
  visibility?: 'GLOBAL' | 'PRIVATE' | 'TENANT_LIST';
  name: string;
  description?: string;
  icon?: string;
  iconBackground?: string;
  mode?: AppMode;
  instructions?: string;
  openingStatement?: string;
  suggestedQuestions?: string[];
  datasetIds?: string[];
  retrievalConfig?: Record<string, unknown>;
  modelName?: string;
  modelProvider?: string;
  runtimeType?: 'NATIVE' | 'SPRING_AI_ALIBABA' | string;
  runtimeRef?: string;
  strategy?: AgentStrategy;
  toolNames?: string[];
  agentMode?: Record<string, unknown>;
  skillIds?: string[];
  approvalRequiredTools?: string[];
  delegateAgentIds?: string[];
  maxIterations?: number;
  maxModelCalls?: number;
  maxToolCalls?: number;
  maxTotalTokens?: number;
  memoryEnabled?: boolean;
  memoryWindow?: number;
  published?: boolean;
  modelSettings?: Record<string, unknown>;
}

// ---- Agent CRUD ----
const listAgents = () => client().agents.list() as Promise<AgentEntity[]>;
const listRuntimes = () => client().agents.listRuntimes();
const createAgentReq = (req: CreateAgentRequestFull) =>
  client().agents.create(req) as Promise<AgentEntity>;
const updateAgentReq = (id: string, req: CreateAgentRequestFull) =>
  client().agents.update(id, req) as Promise<AgentEntity>;
const deleteAgentReq = (id: string) => client().agents.remove(id);

// ---- Chat stream (raw fetch — SSE) ----
function previewStreamReq(id: string, body: { query: string }) {
  return client().agents.previewStream(id, body);
}

// ---- Conversations + history (called by AppStudioApi bag) ----
interface ConversationSummary {
  conversationId: string;
  name?: string;
  userId?: null | string;
  firstMessage?: string;
  updatedAt?: string;
  pinned?: boolean;
}
interface HistoryMessage {
  role: 'ASSISTANT' | 'SYSTEM' | 'USER';
  content: string;
}
const listConversationsReq = (appId: string, limit = 100) =>
  client().agents.listConversations(appId, limit) as Promise<
    ConversationSummary[]
  >;
const fetchHistoryReq = (appId: string, conversationId: string, limit = 500) =>
  client().agents.listHistoryMessages(appId, conversationId, limit) as Promise<
    HistoryMessage[]
  >;

// ---- Annotations ----
interface AppAnnotation {
  id: string;
  appId: string;
  question?: string;
  content?: string;
  enabled?: boolean;
  hitCount?: number;
  createdAt?: string;
  updatedAt?: string;
}
interface AppAnnotationRequest {
  question: string;
  content: string;
  enabled?: boolean;
}
const listAnnotationsReq = (appId: string) =>
  client().agents.listAnnotations(appId) as unknown as Promise<AppAnnotation[]>;
const createAnnotationReq = (appId: string, req: AppAnnotationRequest) =>
  client().agents.createAnnotation(
    appId,
    req,
  ) as unknown as Promise<AppAnnotation>;
const updateAnnotationReq = (
  appId: string,
  id: string,
  req: AppAnnotationRequest,
) =>
  client().agents.updateAnnotation(
    appId,
    id,
    req,
  ) as unknown as Promise<AppAnnotation>;
const deleteAnnotationReq = (appId: string, id: string) =>
  client().agents.deleteAnnotation(appId, id);

// ---- API keys ----
interface AppApiKey {
  id: string;
  appId: string;
  name?: string;
  type?: string;
  token: string;
  createdAt?: string;
  lastUsedAt?: string;
}
const listApiKeysReq = (appId: string) =>
  client().agents.listApiKeys(appId) as unknown as Promise<AppApiKey[]>;
const createApiKeyReq = (appId: string, name?: string) =>
  client().agents.createApiKey(appId, name) as unknown as Promise<AppApiKey>;
const renameApiKeyReq = (appId: string, id: string, name: string) =>
  client().agents.renameApiKey(
    appId,
    id,
    name,
  ) as unknown as Promise<AppApiKey>;
const deleteApiKeyReq = (appId: string, id: string) =>
  client().agents.deleteApiKey(appId, id);

// ---- Metrics / LLM Ops ----
interface AppMetrics {
  appId: string;
  totalConversations: number;
  totalMessages: number;
  userMessages: number;
  assistantMessages: number;
  avgInteractionsPerConversation: number;
  lastActivityAt?: string;
}
interface LlmUsageStats {
  model?: string;
  calls: number;
  errors: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  costMicros: number;
  avgLatencyMs: number;
}
interface LlmCallRecord {
  id: string;
  provider: string;
  model: string;
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
  costMicros?: number;
  latencyMs?: number;
  success: boolean;
  errorType?: string;
  createdAt?: string;
}
const fetchAppMetricsReq = (appId: string) =>
  client().agents.fetchAppMetrics(appId) as unknown as Promise<AppMetrics>;
const fetchTotalReq = () =>
  client().agents.fetchLlmUsage() as unknown as Promise<LlmUsageStats>;
const fetchRecentReq = (limit = 50) =>
  client().agents.fetchRecentLlmCalls(limit) as unknown as Promise<
    LlmCallRecord[]
  >;
const fetchLlmTrendReq = (range: 'HOUR' | 'DAY' | 'WEEK') =>
  client().agents.fetchLlmTrend(range);

// ---- Models / Tools / Datasets ----
interface ModelEntity {
  id: string;
  tenantId?: string;
  providerName: string;
  modelName: string;
  modelType: string;
  enabled: boolean;
  isDefault: boolean;
}
interface ToolView {
  name: string;
  description: string;
  inputSchema?: string;
  label?: string;
  category?: string;
  icon?: string;
  provider?: string;
  connectorId?: string;
  actionId?: string;
  riskLevel?: string;
  configured?: boolean;
}
interface DatasetEntity {
  id: string;
  name: string;
  description?: string;
}
const listModelsReq = (type?: string) =>
  client().models.list({ type }) as unknown as Promise<ModelEntity[]>;
const listToolsReq = () =>
  client().agents.listToolsLite() as unknown as Promise<ToolView[]>;
const listDatasetsReq = () =>
  client().agents.listDatasetsLite() as unknown as Promise<DatasetEntity[]>;

// ---- Workflow draft ----
interface WorkflowEntity {
  id: string;
  appId?: string;
  graph?: unknown;
  version?: string;
  published?: boolean;
  markedName?: string;
  markedComment?: string;
  createdAt?: string;
  publishedAt?: string;
  versionNumber?: number;
  status?: 'ACTIVE' | 'SUPERSEDED' | 'DISABLED';
}
const getWorkflowDraftReq = (appId: string) =>
  client().workflows.getDraft(appId) as unknown as Promise<WorkflowEntity>;
const saveWorkflowDraftReq = (appId: string, graph: unknown) =>
  client().workflows.saveDraft(
    appId,
    graph as WorkflowGraphLike,
  ) as unknown as Promise<WorkflowEntity>;
const publishWorkflowDraftReq = (appId: string) =>
  client().workflows.publishDraft(appId) as unknown as Promise<WorkflowEntity>;
const listWorkflowHistoryReq = (appId: string) =>
  client().workflows.listByApp(appId) as unknown as Promise<WorkflowEntity[]>;
const restoreWorkflowSnapshotReq = (appId: string, snapshotId: string) =>
  client().workflows.restoreSnapshot(appId, snapshotId) as unknown as Promise<WorkflowEntity>;

// ---------------------------------------------------------------------------
// AppStudioApi callback bag — the drawer's built-in panels call these.
// ---------------------------------------------------------------------------
const studioApi: AppStudioApi = {
  saveWorkflowDraft: saveWorkflowDraftReq,
  runWorkflowGraph: (payload) =>
    client().workflows.runGraph(payload as any),
  runWorkflowGraphStream: (payload, opts) =>
    client().workflows.runGraphStream(payload as any, opts),
  cancelWorkflowRun: (runId, reason) => client().workflows.cancelRun(runId, reason),
  pauseWorkflowRun: (runId, reason) => client().workflows.pauseRun(runId, reason),
  resumeWorkflowRun: (runId) => client().workflows.resumeRun(runId),
  signalWorkflowRun: (runId, request) => client().workflows.signalRun(runId, request as any),
  listPublishedWorkflowOptions: () =>
    client().agents.listPublishedWorkflowOptions(),
  listConversations: (appId: string, limit?: number) =>
    listConversationsReq(appId, limit),
  fetchConversationExecutions: (appId, conversationId) => client().agents.fetchConversationExecutions(appId, conversationId),
  fetchConversationModelCalls: (appId, conversationId) => client().agents.fetchConversationModelCalls(appId, conversationId),
  fetchHistory: (appId: string, conversationId: string, limit?: number) =>
    fetchHistoryReq(appId, conversationId, limit),
  listAnnotations: (appId: string) => listAnnotationsReq(appId),
  createAnnotation: (appId: string, req: any) =>
    createAnnotationReq(appId, req),
  updateAnnotation: (appId: string, id: string, req: any) =>
    updateAnnotationReq(appId, id, req),
  deleteAnnotation: (appId: string, id: string) =>
    deleteAnnotationReq(appId, id),
  fetchObservationDeliveryStatus: appId => client().agents.fetchObservationDeliveryStatus(appId),
  fetchObservationTraces: (appId, options) => client().agents.fetchObservationTraces(appId, options),
  fetchObservationTrace: (appId, traceId) => client().agents.fetchObservationTrace(appId, traceId),
  fetchAppMetrics: (appId: string) => fetchAppMetricsReq(appId),
  fetchAppLlmUsage: (appId: string) => client().agents.fetchAppLlmUsage(appId),
  fetchAppRecentLlmCalls: (appId: string, limit = 10) => client().agents.fetchAppRecentLlmCalls(appId, limit),
  fetchAppLlmTrend: (appId: string, range: 'HOUR' | 'DAY' | 'WEEK') => client().agents.fetchAppLlmTrend(appId, range),
  fetchLlmUsage: () => fetchTotalReq() as any,
  fetchRecentLlmCalls: (limit?: number) => fetchRecentReq(limit) as any,
  fetchLlmTrend: (range: 'HOUR' | 'DAY' | 'WEEK') => fetchLlmTrendReq(range) as any,
  async updateApiAccess(appId, enableApi) {
    const result = await client().agents.updateApiAccess(appId, enableApi);
    // Keep the draft object identity. Replacing it resets the drawer's unsaved form.
    const row = agents.value.find(app => app.id === appId);
    if (row) row.enableApi = result.enableApi;
    if (drawerApp.value?.id === appId) drawerApp.value.enableApi = result.enableApi;
    return result;
  },
  listApiKeys: (appId: string) => listApiKeysReq(appId) as any,
  createApiKey: (appId: string, name?: string) =>
    createApiKeyReq(appId, name) as any,
  renameApiKey: (appId: string, id: string, name: string) =>
    renameApiKeyReq(appId, id, name) as any,
  deleteApiKey: (appId: string, id: string) => deleteApiKeyReq(appId, id),
};

// ---------------------------------------------------------------------------
// Navigation helpers — routed via useRouter(); wrapped in try/catch so hosts
// that lack the expected routes (AgentChat, ModelList) don't blow up.
// ---------------------------------------------------------------------------
const router = useRouter();

function openChat(a: AgentEntity) {
  try {
    router?.push({ name: 'AgentChat', params: { id: a.id } });
  } catch {
    // Host doesn't have an AgentChat route — silently no-op.
  }
}

// ---------------------------------------------------------------------------
// Chat iframe config — minimal port of #/adapter/chat-iframe-config.ts, sans
// any @vben/preferences / @vben/stores dependency. `context.user` stays null
// (hosts can wrap the iframe in their own theme provider if needed).
// ---------------------------------------------------------------------------
interface AgentLike {
  id?: string;
  name?: string;
  mode?: string;
  workflowId?: string;
}

type HostTheme = 'dark' | 'light';

/**
 * iframe 的主题必须来自宿主，而不是在组件库里写死。优先兼容常见的
 * `data-theme="dark|light"` 约定，同时兼容 Ant Design/Tailwind 常用的
 * `<html class="dark">`。
 */
const hostTheme = ref<HostTheme>('light');
let themeObserver: MutationObserver | null = null;

function readHostTheme(): HostTheme {
  if (typeof document === 'undefined') return 'light';
  const root = document.documentElement;
  if (root.dataset.theme === 'dark' || root.dataset.theme === 'light') {
    return root.dataset.theme;
  }
  return root.classList.contains('dark') ? 'dark' : 'light';
}

function syncHostTheme() {
  hostTheme.value = readHostTheme();
}

function resolveIframeBase(): string {
  const raw = (
    import.meta.env.VITE_CHAT_IFRAME_BASE as string | undefined
  )?.trim();
  const base = raw && raw.length > 0 ? raw : '/chat/';
  return base.endsWith('/') ? base : `${base}/`;
}

function buildChatIframeConfig(
  agent: AgentLike | null,
  options: { debug?: boolean; timeoutMs?: number } = {},
): ChatIframeConfig {
  const src = resolveIframeBase();
  const label = agent?.name || agent?.id || 'spring-agent';
  const workflowId = agent?.workflowId;
  return {
    src,
    title: agent?.name ? `调试：${agent.name}` : '调试与预览',
    sessionKey: `${agent?.mode ?? 'agent'}-${agent?.id ?? 'draft'}`,
    params: {
      // `mode` belongs to the chat UI and must remain Copilot.
      // Backend routing uses a separate parameter to avoid changing iframe UI mode.
      mode: 'Copilot',
      accessMode: options.debug ? 'debug' : 'internal',
      label,
      appId: agent?.id,
      // Debug defaults to the mutable draft (backend invariant: draft id == appId).
      // A concrete workflow version is only supplied by an explicit version picker.
      workflowId: options.debug ? undefined : workflowId,
      timeoutMs: options.timeoutMs ?? (options.debug ? 120_000 : undefined),
    },
    context: {
      appId: agent?.id,
      appMode: agent?.mode,
      appName: agent?.name,
      user: null,
      theme: hostTheme.value,
    },
  };
}

// ---------------------------------------------------------------------------
// Reactive state — direct port of the original list.vue.
// ---------------------------------------------------------------------------
const agents = ref<AgentEntity[]>([]);
const llmModels = ref<ModelEntity[]>([]);
const runtimeTypes = ref<string[]>(['NATIVE']);
const tools = ref<ToolView[]>([]);
const datasets = ref<DatasetEntity[]>([]);
const loading = ref(false);
const llmLoaded = ref(false);

const keyword = ref('');
/**
 * 按"应用类型"(mode)过滤 —— 对应 Dify 的 chat / agent / workflow / completion 家族。
 * 'ALL' 表示不过滤。
 */
const filterMode = ref<'ALL' | AppMode>(props.initialMode ?? 'ALL');
/** Draft vs published filter — Dify's "只看已发布 / 只看草稿" toggle. */
const filterPublished = ref<'all' | 'draft' | 'published'>('all');

const layout = ref<'grid' | 'list'>('grid');
function resetFilters() {
  keyword.value = '';
  filterMode.value = 'ALL';
  filterPublished.value = 'all';
}

const showCreate = ref(false);
const submitting = ref(false);
/**
 * Dify-style two-step create: first pick an "app type" from CreateAppModal,
 * then land in the config form with defaults seeded from that choice.
 */
const showTypePicker = ref(false);
const editingId = ref<null | string>(null);
/**
 * Basic-info edit form — the "编辑基本信息" surface intentionally only carries
 * the four presentation fields (name / icon / iconBackground / description).
 */
const form = reactive({
  name: '',
  description: '',
  icon: '',
  iconBackground: '',
  appCode: '',
  visibility: 'PRIVATE' as 'GLOBAL' | 'PRIVATE' | 'TENANT_LIST',
});

// Dify's app-card mode icons — colored square with an emoji
const ICONS = ['🤖', '💬', '🧠', '🎯', '🛠', '📊', '💡', '⚡', '🔎', '📎'];
// Background colors for icon picker
const BGS = [
  '#FFF4ED', '#EEF4FF', '#EFFDF4', '#FEF3F2',
  '#FFF8E6', '#FDF2FA', '#F0F9FF', '#F0FDF9',
];
function modeLabel(m?: string): string {
  if (m === 'chat') return 'Chat';
  if (m === 'chatflow') return 'Chatflow';
  if (m === 'workflow') return 'Workflow';
  if (m === 'completion') return 'Completion';
  return 'Agent';
}
function fromNow(iso?: string): string {
  if (!iso) return '';
  const t = new Date(iso).getTime();
  if (Number.isNaN(t)) return '';
  const diff = (Date.now() - t) / 1000;
  if (diff < 60) return '刚刚';
  if (diff < 3600) return `${Math.floor(diff / 60)} 分钟前`;
  if (diff < 86_400) return `${Math.floor(diff / 3600)} 小时前`;
  if (diff < 86_400 * 30) return `${Math.floor(diff / 86_400)} 天前`;
  return new Date(iso).toLocaleDateString('zh-CN');
}

function strategyLabel(s?: string): string {
  if (s === 'REACT') return 'ReAct';
  if (s === 'FUNCTION_CALLING') return 'Function Calling';
  if (s === 'PLAN_EXECUTE') return 'Plan & Execute';
  return s ?? '';
}
function modelLabel(a: AgentEntity): string {
  if (a.modelProvider && a.modelName) {
    return `${a.modelProvider} · ${a.modelName}`;
  }
  if (a.modelName) return a.modelName;
  return '未选择模型';
}

const matches = computed(() => {
  const q = keyword.value.trim().toLowerCase();
  return agents.value.filter((a) => {
    if (filterMode.value !== 'ALL' && a.mode !== filterMode.value) return false;
    if (!q) return true;
    return (
      a.name.toLowerCase().includes(q) ||
      (a.description ?? '').toLowerCase().includes(q) ||
      (a.instructions ?? '').toLowerCase().includes(q)
    );
  });
});

const filtered = computed(() => {
  if (filterPublished.value === 'all') return matches.value;
  return matches.value.filter(a => (a.published === true) === (filterPublished.value === 'published'));
});
const statusOptions = computed(() => {
  const published = matches.value.filter(a => a.published === true).length;
  return [
    { key: 'all', label: '全部', count: matches.value.length },
    { key: 'published', label: '已发布', count: published },
    { key: 'draft', label: '草稿', count: matches.value.length - published },
  ] as const;
});

async function refresh() {
  loading.value = true;
  try {
    agents.value = await listAgents();
  } catch (e: any) {
    // 后端 401/404/网络断开等都在这里兜住 —— 不能让异常冒到
    // onMounted 里变成 unhandledrejection,那会触发 vite 错误覆盖层,
    // 视觉上像 <KeepAlive> 里的路由切换全部白屏。
    agents.value = [];
    message.error(`加载应用列表失败：${e?.message ?? e}`);
  } finally {
    loading.value = false;
  }
}

async function loadDeps() {
  try {
    runtimeTypes.value = (await listRuntimes()).map((item) => item.type);
  } catch {
    runtimeTypes.value = ['NATIVE'];
  }
  try {
    llmModels.value = await listModelsReq('LLM');
  } catch {
    llmModels.value = [];
  } finally {
    llmLoaded.value = true;
  }
  try {
    tools.value = await listToolsReq();
  } catch {
    tools.value = [];
  }
  try {
    datasets.value = await listDatasetsReq();
  } catch {
    datasets.value = [];
  }
}

function openTypePicker() {
  showTypePicker.value = true;
}

/**
 * Dify-parity create flow — always creates an `apps` row and refreshes the list
 * in place. Creating an app must never be gated on model availability.
 *
 * The 4 app types map to Dify's `mode` field on the `apps` row so a single
 * table backs the whole family:
 *   chatbot        → mode='chat'         · REACT
 *   agent          → mode='agent'        · FUNCTION_CALLING
 *   workflow       → mode='workflow'     · FUNCTION_CALLING + empty graph seed
 *   text-generator → mode='completion'   · PLAN_EXECUTE, memory off
 */
async function onCreateApp(payload: {
  appType: AppType;
  name: string;
  description: string;
  icon: { emoji: string; background: string };
}) {
  if (!llmLoaded.value) {
    await loadDeps();
  }
  const defaultModel =
    llmModels.value.find((m) => m.isDefault) ?? llmModels.value[0];

  const modeByType: Record<string, AppMode> = {
    agent: 'agent',
    chatbot: 'chat',
    chatflow: 'chatflow',
    'text-generator': 'completion',
    workflow: 'workflow',
  };
  const strategyByType: Record<string, AgentStrategy> = {
    agent: 'FUNCTION_CALLING',
    chatbot: 'REACT',
    chatflow: 'REACT',
    'text-generator': 'PLAN_EXECUTE',
    workflow: 'FUNCTION_CALLING',
  };
  const mode = modeByType[payload.appType] ?? 'agent';
  const strategy = strategyByType[payload.appType] ?? 'REACT';
  const maxIterations = payload.appType === 'text-generator' ? 3 : 6;
  const memoryWindow = payload.appType === 'text-generator' ? 0 : 20;

  submitting.value = true;
  try {
    await createAgentReq({
      name: payload.name,
      published: false,
      description: payload.description || undefined,
      icon: payload.icon.emoji,
      iconBackground: payload.icon.background,
      mode,
      instructions: payload.description || undefined,
      modelName: defaultModel?.modelName ?? undefined,
      modelProvider: defaultModel?.providerName ?? undefined,
      strategy,
      toolNames: [],
      agentMode: mode === 'agent' ? { tools: [], mcpServers: [] } : undefined,
      maxIterations,
      memoryEnabled: memoryWindow > 0,
      memoryWindow,
    });
    message.success(`已创建「${payload.name}」`);
    await refresh();
  } catch (e: any) {
    message.error(e?.message ?? '创建失败');
  } finally {
    submitting.value = false;
  }
}

// ---------------------------------------------------------------------------
// Design drawer — click a card to open a Dify-style drawer where the user can
// design the app. Workflow-mode apps see the DAG canvas; others see the
// orchestrate/preview two-pane. Persisted via updateAgent().
// ---------------------------------------------------------------------------
const drawerOpen = ref(false);
const drawerApp = ref<AgentEntity | null>(null);
/**
 * Draft-workflow graph JSON prefetched for the currently open drawer. Only
 * populated for workflow / chatflow apps.
 */
const drawerGraphJson = ref<string>('');
const drawerWorkflowHistory = ref<WorkflowEntity[]>([]);

/**
 * 抽屉里挂 ChatIframePanel / FlowDesigner 的调试 iframe 配置。每次打开抽屉时
 * 按当前 app 重新构造 —— session key 走 mode+id，切换 app 不会串会话。
 */
const drawerChatConfig = computed<ChatIframeConfig | null>(() =>
  drawerApp.value
    ? buildChatIframeConfig(drawerApp.value as AgentLike, { debug: true })
    : null,
);

let openRevision = 0;
async function openDesigner(a: AgentEntity) {
  const revision = ++openRevision;
  drawerApp.value = a;
  drawerGraphJson.value = '';
  drawerWorkflowHistory.value = [];
  // Prefetch the draft BEFORE opening the drawer for flow-mode apps so
  // FlowDesigner mounts with the real payload already on `props` (avoids a
  // race with initGraph()'s setTimeout(10) seed).
  if (a.mode === 'workflow' || a.mode === 'chatflow') {
    try {
      const [draft, history] = await Promise.all([
        getWorkflowDraftReq(a.id),
        listWorkflowHistoryReq(a.id).catch(() => []),
      ]);
      if (revision !== openRevision) return;
      if (!draft?.graph) throw new Error('无法获取流程草稿，请重新打开应用');
      drawerGraphJson.value = JSON.stringify(draft.graph);
      drawerWorkflowHistory.value = history.filter((item) => item.published === true);
    } catch (error: any) {
      if (revision === openRevision) message.error(error?.message || '加载流程草稿失败，请重试');
      return;
    }
  } else {
    try {
      const [versions, config] = await Promise.all([
        client().agents.listVersions(a.id).catch(() => []),
        a.mode === 'agent' ? client().agents.getModelConfig(a.id) : null,
      ]);
      if (revision !== openRevision) return;
      if (config) drawerApp.value = { ...a, userInputFormJson: config.userInputFormJson };
      drawerWorkflowHistory.value = versions.map((version) => ({
        id: version.id,
        versionNumber: version.versionNumber,
        version: `v${version.versionNumber}`,
        status: version.status,
        markedComment: version.changeSummary,
        publishedAt: version.publishedAt,
      }));
    } catch (error: any) {
      if (revision !== openRevision) return;
      if (a.mode === 'agent') {
        message.error(error?.message || '读取应用调用参数失败，请重试');
        return;
      }
      drawerWorkflowHistory.value = [];
    }
  }
  drawerOpen.value = true;
  if (!llmLoaded.value) loadDeps();
}

/**
 * Safely parse the drawer's serialised retrieval config so we can hand the
 * backend a plain object. Empty / malformed input returns undefined.
 */
function parseRetrievalConfig(
  json?: string,
): Record<string, unknown> | undefined {
  if (!json) return undefined;
  try {
    const v = JSON.parse(json);
    return v && typeof v === 'object' && !Array.isArray(v) ? v : undefined;
  } catch {
    return undefined;
  }
}

interface DrawerSavePayload {
  userInputForm?: Record<string, unknown>;
  appId: string;
  mode: AppMode;
  graphJson?: string;
  name?: string;
  instructions?: string;
  openingStatement?: string;
  modelName?: string;
  modelProvider?: string;
  runtimeType?: 'NATIVE' | 'SPRING_AI_ALIBABA' | string;
  runtimeRef?: string;
  modelSettings?: Record<string, unknown>;
  toolNames?: string[];
  agentMode?: Record<string, unknown>;
  skillIds?: string[];
  datasetIds?: string[];
  retrievalConfigJson?: string;
  strategy?: AgentStrategy;
  maxIterations?: number;
  maxModelCalls?: number;
  maxToolCalls?: number;
  maxTotalTokens?: number;
  memoryEnabled?: boolean;
  memoryWindow?: number;
}

async function persistDrawerDraft(payload: DrawerSavePayload) {
  const existing = agents.value.find((x) => x.id === payload.appId);
  await updateAgentReq(payload.appId, {
      name: payload.name ?? existing?.name ?? '',
      mode: payload.mode,
      instructions: payload.instructions,
      openingStatement: payload.openingStatement,
      modelName: payload.modelName ?? existing?.modelName,
      modelProvider: payload.modelProvider ?? existing?.modelProvider,
      runtimeType: payload.runtimeType ?? existing?.runtimeType ?? 'NATIVE',
      runtimeRef: payload.runtimeRef,
      modelSettings: payload.modelSettings,
      userInputForm: payload.mode === 'agent' ? payload.userInputForm : undefined,
      strategy: payload.strategy ?? (existing?.strategy as AgentStrategy) ?? 'REACT',
      toolNames: payload.toolNames ?? [],
      agentMode: payload.agentMode ?? parseRetrievalConfig(existing?.agentModeJson),
      skillIds: payload.skillIds ?? [],
      datasetIds: payload.datasetIds ?? [],
      retrievalConfig: parseRetrievalConfig(payload.retrievalConfigJson),
      maxIterations: payload.maxIterations ?? existing?.maxIterations,
      maxModelCalls: payload.maxModelCalls ?? existing?.maxModelCalls,
      maxToolCalls: payload.maxToolCalls ?? existing?.maxToolCalls,
      maxTotalTokens: payload.maxTotalTokens ?? existing?.maxTotalTokens,
      memoryEnabled: payload.memoryEnabled ?? existing?.memoryEnabled,
      memoryWindow: payload.memoryWindow ?? existing?.memoryWindow,
      approvalRequiredTools: safeParseArray(existing?.approvalToolsJson),
      delegateAgentIds: safeParseArray(existing?.delegateAgentIdsJson),
      published: existing?.published,
  });
  if ((payload.mode === 'workflow' || payload.mode === 'chatflow') && payload.graphJson) {
    let parsed: unknown;
    try {
      parsed = JSON.parse(payload.graphJson);
    } catch {
      throw new Error('画布数据无法解析');
    }
    await saveWorkflowDraftReq(payload.appId, parsed);
  }
}

async function onDrawerSave(payload: DrawerSavePayload) {
  submitting.value = true;
  try {
    await persistDrawerDraft(payload);
    message.success('已保存');
    await refresh();
    const fresh = agents.value.find((x) => x.id === payload.appId);
    if (fresh && drawerApp.value?.id === payload.appId) {
      drawerApp.value = { ...fresh, userInputFormJson: payload.userInputForm
        ? JSON.stringify(payload.userInputForm) : drawerApp.value.userInputFormJson };
    }
  } catch (e: any) {
    message.error(e?.message ?? '保存失败');
  } finally {
    submitting.value = false;
  }
}

/**
 * Brand popover → 编辑信息 shortcut. Reuses the same basic-info modal the
 * card ⋯ menu opens; the drawer stays open so the user can drop back into
 * design after saving.
 */
function onDrawerEditInfo(payload: { appId: string }) {
  const a = agents.value.find((x) => x.id === payload.appId);
  if (a) openEdit(a);
}
function onDrawerExportDsl(_payload: { appId: string }) {
  message.info('导出 DSL 功能开发中');
}
function onDrawerDuplicate(_payload: { appId: string }) {
  message.info('复制应用功能开发中');
}

async function onDrawerPublish(payload: DrawerSavePayload) {
  try {
    // Save and publish are deliberately sequential: an immutable version must
    // snapshot exactly the draft visible in the designer.
    await persistDrawerDraft(payload);
    const app = agents.value.find((item) => item.id === payload.appId);
    const flowMode = app?.mode === 'workflow' || app?.mode === 'chatflow';
    if (flowMode) {
      await publishWorkflowDraftReq(payload.appId);
    } else {
      await client().agents.publishVersion(payload.appId, '从应用设计器发布');
    }
    message.success('已发布新版本');
    await refresh();
    if (drawerApp.value?.id === payload.appId) {
      const fresh = agents.value.find(x => x.id === payload.appId);
      if (!flowMode && payload.userInputForm) {
        drawerApp.value = { ...(fresh ?? drawerApp.value), userInputFormJson: JSON.stringify(payload.userInputForm) };
      } else if (fresh) {
        drawerApp.value.published = fresh.published;
        drawerApp.value.status = fresh.status;
        drawerApp.value.enableApi = fresh.enableApi;
      }
    }
    if (flowMode) {
      drawerWorkflowHistory.value = (await listWorkflowHistoryReq(payload.appId))
        .filter((item) => item.published === true);
    } else {
      drawerWorkflowHistory.value = (await client().agents.listVersions(payload.appId)).map((version) => ({
        id: version.id,
        versionNumber: version.versionNumber,
        version: `v${version.versionNumber}`,
        status: version.status,
        markedComment: version.changeSummary,
        publishedAt: version.publishedAt,
      }));
    }
  } catch (e: any) {
    message.error(e?.message ?? '发布失败');
  }
}

async function onDrawerRestore(payload: { appId: string; snapshotId: string }) {
  try {
    const app = agents.value.find((item) => item.id === payload.appId);
    if (app?.mode !== 'workflow' && app?.mode !== 'chatflow') {
      await client().agents.rollbackVersion(payload.appId, payload.snapshotId, '从应用设计器回滚');
      if (app?.mode === 'agent' && drawerApp.value?.id === payload.appId) {
        await refresh();
        const fresh = agents.value.find(item => item.id === payload.appId);
        const config = await client().agents.getModelConfig(payload.appId);
        if (fresh && drawerApp.value?.id === payload.appId) drawerApp.value = { ...fresh, userInputFormJson: config?.userInputFormJson };
      }
      drawerWorkflowHistory.value = (await client().agents.listVersions(payload.appId)).map((version) => ({
        id: version.id,
        versionNumber: version.versionNumber,
        version: `v${version.versionNumber}`,
        status: version.status,
        markedComment: version.changeSummary,
        publishedAt: version.publishedAt,
      }));
      message.success('已回滚并发布新版本');
      return;
    }
    const draft = await restoreWorkflowSnapshotReq(payload.appId, payload.snapshotId);
    drawerGraphJson.value = draft.graph ? JSON.stringify(draft.graph) : '';
    message.success('已恢复到所选发布版本，请保存或重新发布');
  } catch (e: any) {
    message.error(e?.message ?? '恢复失败');
  }
}

async function onDrawerDisableVersion(payload: { appId: string; versionId: string }) {
  try {
    await client().agents.disableVersion(payload.appId, payload.versionId);
    drawerWorkflowHistory.value = (await client().agents.listVersions(payload.appId)).map((version) => ({
      id: version.id,
      versionNumber: version.versionNumber,
      version: `v${version.versionNumber}`,
      status: version.status,
      markedComment: version.changeSummary,
      publishedAt: version.publishedAt,
    }));
    message.success('已停用该版本，生产请求将停止使用它');
  } catch (e: any) {
    message.error(e?.message ?? '停用失败');
  }
}

/**
 * Handle the drawer's `preview` event — pipe the SSE chat stream into the
 * preview pane. Only used for non-workflow modes.
 */
async function onDrawerPreview(payload: {
  appId: string;
  query: string;
  onChunk: (t: string) => void;
  onDone: () => void;
  onError: (m: string) => void;
}) {
  try {
    const res = await previewStreamReq(payload.appId, { query: payload.query });
    if (!res.ok || !res.body) {
      payload.onError(`预览失败：${res.status}`);
      return;
    }
    for await (const { event, data } of readSseEvents(res)) {
      if (event !== 'result') continue;
      try {
        const r = JSON.parse(data);
        if (r.text) payload.onChunk(String(r.text));
      } catch {
        // ignore malformed frame
      }
    }
    payload.onDone();
  } catch (e: any) {
    payload.onError(String(e?.message ?? e));
  }
}

function openEdit(a: AgentEntity) {
  editingId.value = a.id;
  form.name = a.name;
  form.description = a.description ?? '';
  form.icon = a.icon ?? '';
  form.iconBackground = a.iconBackground ?? '';
  form.appCode = a.appCode ?? '';
  form.visibility = a.visibility ?? 'PRIVATE';
  showCreate.value = true;
}

/**
 * Save the trimmed basic-info form. Carries over every other field from the
 * existing entity so the PUT doesn't clobber model / strategy / tools /
 * instructions / memory / published state — those live in the design drawer.
 */
async function submitCreate() {
  if (!form.name) {
    message.warning('请填写名称');
    return;
  }
  if (!editingId.value) return;
  const existing = agents.value.find((x) => x.id === editingId.value);
  if (!existing) {
    message.error('未找到应用');
    return;
  }
  submitting.value = true;
  try {
    const body: CreateAgentRequestFull = {
      name: form.name,
      description: form.description || undefined,
      icon: form.icon || undefined,
      iconBackground: form.iconBackground || undefined,
      appCode: form.appCode || undefined,
      visibility: form.visibility,
      mode: existing.mode,
      instructions: existing.instructions,
      openingStatement: existing.openingStatement,
      modelName: existing.modelName,
      modelProvider: existing.modelProvider,
      runtimeType: existing.runtimeType,
      runtimeRef: existing.runtimeRef,
      strategy: (existing.strategy as AgentStrategy) ?? 'REACT',
      toolNames: existing.toolNamesJson
        ? safeParseArray(existing.toolNamesJson)
        : [],
      skillIds: existing.skillIdsJson
        ? safeParseArray(existing.skillIdsJson)
        : [],
      agentMode: parseRetrievalConfig(existing.agentModeJson),
      datasetIds: safeParseArray(existing.datasetIdsJson),
      retrievalConfig: parseRetrievalConfig(existing.retrievalConfigJson),
      modelSettings: parseRetrievalConfig(existing.modelSettingsJson),
      maxIterations: existing.maxIterations,
      maxModelCalls: existing.maxModelCalls,
      maxToolCalls: existing.maxToolCalls,
      maxTotalTokens: existing.maxTotalTokens,
      approvalRequiredTools: safeParseArray(existing.approvalToolsJson),
      delegateAgentIds: safeParseArray(existing.delegateAgentIdsJson),
      memoryEnabled: existing.memoryEnabled,
      memoryWindow: existing.memoryWindow,
      published: existing.published,
    };
    await updateAgentReq(editingId.value, body);
    message.success('已更新');
    showCreate.value = false;
    editingId.value = null;
    await refresh();
  } finally {
    submitting.value = false;
  }
}

function safeParseArray(json?: string): string[] {
  if (!json) return [];
  try {
    const v = JSON.parse(json);
    return Array.isArray(v) ? v.map(String) : [];
  } catch {
    return [];
  }
}

function remove(a: AgentEntity) {
  Modal.confirm({
    maskClosable: false,
    title: '删除智能体',
    content: `确认删除「${a.name}」？相关对话历史仍会保留在数据库中。`,
    okText: '删除',
    okType: 'danger',
    onOk: async () => {
      await deleteAgentReq(a.id);
      message.success('已删除');
      await refresh();
    },
  });
}

// ---- share embed modal ----
const showShare = ref(false);
const shareAgent = ref<AgentEntity | null>(null);

function openShare(a: AgentEntity) {
  shareAgent.value = a;
  showShare.value = true;
}

const shareUrl = computed(() => {
  // SSR guard: only rendered inside the (closed-by-default) share modal, but
  // don't rely on antd Modal's lazy mount to keep `window` alive.
  if (!shareAgent.value || typeof window === 'undefined') return '';
  return `${window.location.origin}/embed/agent/${shareAgent.value.id}`;
});

const iframeSnippet = computed(() =>
  shareUrl.value
    ? `<iframe src="${shareUrl.value}" width="420" height="620" style="border:1px solid #eee;border-radius:8px" allow="microphone"></iframe>`
    : '',
);

async function copyText(txt: string) {
  try {
    await navigator.clipboard.writeText(txt);
    message.success('已复制');
  } catch {
    message.error('复制失败，请手动选中');
  }
}

onMounted(() => {
  syncHostTheme();
  themeObserver = new MutationObserver(syncHostTheme);
  themeObserver.observe(document.documentElement, {
    attributes: true,
    attributeFilter: ['class', 'data-theme'],
  });

  // 两个都是 async fn,但不 await —— 显式 .catch 兜住 unhandledrejection,
  // 避免任何一次网络失败把 <KeepAlive> 缓存里的组件挂坏。
  refresh().catch(() => {});
  loadDeps().catch(() => {});
});

// 无论宿主是停用 KeepAlive 缓存还是直接卸载页面，都先关闭所有 Teleport
// 弹层。只关闭 drawerOpen 不够：创建、分享和类型选择弹窗同样会挂到 body，
// 任意一个残留都会用全屏遮罩盖住下一条路由。
function closeTransientUi() {
  openRevision++;
  drawerOpen.value = false;
  showCreate.value = false;
  showShare.value = false;
  showTypePicker.value = false;
  // The card ⋯ menu (shadcn DropdownMenu) also teleports to body — close it too so a
  // floating menu never survives a route change / KeepAlive deactivation.
  openMenuFor.value = null;
}

function disconnectThemeObserver() {
  themeObserver?.disconnect();
  themeObserver = null;
}

onDeactivated(closeTransientUi);
onBeforeUnmount(() => {
  disconnectThemeObserver();
  closeTransientUi();
});
</script>

<template>
  <div class="agent-apps-page as-management">
    <header class="as-page-header">
      <div class="as-page-header-main">
        <div class="as-page-logo" aria-hidden="true"><Blocks /></div>
        <div class="as-page-header-text">
          <h1 class="as-page-title">应用工坊</h1>
          <div class="as-page-subtitle">管理智能体、对话、工作流与文本生成应用</div>
        </div>
      </div>
      <div class="as-page-header-controls">
        <Button type="primary" @click="openTypePicker"><Plus />新建应用</Button>
      </div>
    </header>

    <div class="as-management-toolbar aa-toolbar">
      <div class="as-filter-tabs" role="group" aria-label="发布状态">
        <AsShadcnButton
          v-for="option in statusOptions"
          :key="option.key"
          variant="ghost"
          class="aa-pub-tab"
          :aria-pressed="filterPublished === option.key"
          @click="filterPublished = option.key"
        >
          {{ option.label }}<span class="aa-pub-count as-filter-count">{{ option.count }}</span>
        </AsShadcnButton>
      </div>
      <div class="aa-controls">
        <Input v-model:value="keyword" class="aa-search" placeholder="搜索应用名称、描述或指令" aria-label="搜索应用" allow-clear>
          <template #prefix><Search :size="16" /></template>
        </Input>
        <Select
          v-model:value="filterMode"
          aria-label="应用类型"
          :options="[
            { label: '全部类型', value: 'ALL' },
            { label: '对话', value: 'chat' },
            { label: '智能体', value: 'agent' },
            { label: '工作流', value: 'workflow' },
            { label: 'Chatflow', value: 'chatflow' },
            { label: '文本生成', value: 'completion' },
          ]"
          style="width: 122px; flex: none"
        />
        <div class="as-management-segments aa-layout" role="group" aria-label="视图">
          <AsShadcnButton variant="ghost" size="icon-sm" aria-label="网格视图" title="网格视图"
            :aria-pressed="layout === 'grid'" @click="layout = 'grid'"><LayoutGrid /></AsShadcnButton>
          <AsShadcnButton variant="ghost" size="icon-sm" aria-label="列表视图" title="列表视图"
            :aria-pressed="layout === 'list'" @click="layout = 'list'"><List /></AsShadcnButton>
        </div>
      </div>
    </div>

    <div v-if="loading && agents.length === 0" class="as-management-grid">
      <Card variant="management" v-for="n in 6" :key="n">
        <Skeleton :active="true" :paragraph="{ rows: 3 }" />
      </Card>
    </div>

    <Spin :spinning="loading && agents.length > 0">
      <div v-if="filtered.length" class="as-management-grid" :class="{ 'as-catalog-list': layout === 'list' }">
        <Card variant="management"
          v-for="a in filtered"
          :key="a.id"
          class="aa-card"
          body-class="as-catalog-details"
          :title="a.name"
          @click="openDesigner(a)"
        >
          <template #icon>
            <AppGlyph :mode="a.mode" :name="a.name" :icon="a.icon" :background="a.iconBackground" />
          </template>
          <template #title>
            <span class="aa-title" :title="a.name">{{ a.name }}</span>
          </template>
          <template #subtitle>
            <span class="aa-type" :data-mode="a.mode">{{ modeLabel(a.mode) }}</span>
            <span v-if="strategyLabel(a.strategy)" class="aa-strategy">{{ strategyLabel(a.strategy) }}</span>
          </template>
          <p v-if="a.description || a.instructions" class="aa-desc" :title="a.description || a.instructions">
            {{ a.description || a.instructions }}
          </p>
          <div class="aa-runtime">
            <span class="aa-model" :title="modelLabel(a)">
              <Cpu :size="15" aria-hidden="true" /><span>{{ modelLabel(a) }}</span>
            </span>
            <span v-if="a.maxIterations" class="aa-rounds" :title="`最多 ${a.maxIterations} 轮`">
              <Repeat2 :size="15" aria-hidden="true" />{{ a.maxIterations }} 轮
            </span>
          </div>
          <template #meta>
            <span class="aa-status" :class="{ published: a.published }">
              {{ a.published ? '已发布' : '草稿' }}
            </span>
          </template>
          <template #actions>
            <time v-if="fromNow(a.updatedAt)" class="aa-time" :datetime="a.updatedAt" :title="a.updatedAt">
              更新于 {{ fromNow(a.updatedAt) }}
            </time>
          </template>

          <!-- Shared shadcn application actions. -->
          <template #badge>
            <DropdownMenu :open="openMenuFor === a.id" @update:open="openMenuFor = $event ? a.id : null">
              <DropdownMenuTrigger as-child>
                <Button type="text" size="small" :aria-label="`${a.name} 更多操作`" class="aa-menu" @click.stop><Ellipsis /></Button>
              </DropdownMenuTrigger>
              <DropdownMenuContent align="end" class="w-44">
                <DropdownMenuItem @select="openDesigner(a); closeCardMenu()"><Workflow />设计应用</DropdownMenuItem>
                <DropdownMenuItem @select="openChat(a); closeCardMenu()"><MessagesSquare />独立对话</DropdownMenuItem>
                <DropdownMenuItem @select="openEdit(a); closeCardMenu()"><Pencil />编辑基本信息</DropdownMenuItem>
                <DropdownMenuItem @select="openPermissions(a); closeCardMenu()"><ShieldCheck />数据权限</DropdownMenuItem>
                <DropdownMenuItem @select="openShare(a); closeCardMenu()"><Share2 />分享嵌入</DropdownMenuItem>
                <DropdownMenuSeparator />
                <DropdownMenuItem class="text-destructive" @select="remove(a); closeCardMenu()"><Trash2 />删除</DropdownMenuItem>
              </DropdownMenuContent>
            </DropdownMenu>
          </template>
        </Card>
      </div>

      <div v-else-if="!loading" class="as-management-empty">
        <Empty :description="agents.length ? '没有符合筛选条件的应用' : '还没有应用，点击「新建应用」开始创建'" />
        <Button v-if="agents.length" @click="resetFilters">清除筛选</Button>
      </div>
    </Spin>

    <Modal
      v-model:open="showCreate"
      :mask-closable="false"
      title="编辑基本信息"
      width="520px"
      :confirm-loading="submitting"
      ok-text="保存"
      @ok="submitCreate"
    >
      <Form :model="form" layout="vertical">
        <FormItem label="图标">
          <div class="flex flex-wrap gap-1">
            <AsShadcnButton variant="ghost"
              v-for="ic in ICONS"
              :key="ic"
              type="button"
              class="aa-emoji-btn"
              :class="{ 'aa-emoji-btn--on': form.icon === ic }"
              :style="{ background: form.iconBackground || '#F3F4F6' }"
              @click="form.icon = ic"
            >
              {{ ic }}
            </AsShadcnButton>
          </div>
        </FormItem>
        <FormItem label="背景颜色">
          <div class="flex flex-wrap gap-1">
            <AsShadcnButton variant="ghost"
              v-for="bg in BGS"
              :key="bg"
              type="button"
              class="aa-bg-btn"
              :class="{ 'aa-bg-btn--on': form.iconBackground === bg }"
              :style="{ background: bg }"
              @click="form.iconBackground = bg"
            />
          </div>
        </FormItem>
        <FormItem label="名称" required>
          <Input v-model:value="form.name" placeholder="例如 report-writer" />
        </FormItem>
        <FormItem label="描述">
          <Textarea
            v-model:value="form.description"
            :rows="3"
            placeholder="一句话说明这个智能体在做什么 —— 显示在卡片上"
          />
        </FormItem>
        <FormItem label="内部应用编码">
          <Input
            v-model:value="form.appCode"
            placeholder="例如 campus-admin-assistant"
          />
        </FormItem>
        <FormItem label="租户可见范围">
          <Select
            v-model:value="form.visibility"
            :options="[
              { label: '仅当前租户', value: 'PRIVATE' },
              { label: '所有租户（根租户共享）', value: 'GLOBAL' },
              { label: '指定租户（预留）', value: 'TENANT_LIST' },
            ]"
          />
        </FormItem>
      </Form>
    </Modal>

    <Modal
      v-model:open="showShare"
      :mask-closable="false"
      :title="shareAgent ? `分享 · ${shareAgent.name}` : '分享'"
      width="640px"
      :footer="null"
    >
      <div class="mb-2 text-xs text-gray-500">
        无登录嵌入。iframe 到你的站点即可用，会话会自动保存到浏览器
        localStorage。
      </div>
      <div class="mb-1 text-xs font-medium">直链</div>
      <div class="mb-3 flex gap-2">
        <Input :value="shareUrl" readonly class="flex-1" />
        <Button @click="copyText(shareUrl)">复制</Button>
      </div>
      <div class="mb-1 text-xs font-medium">iframe 嵌入代码</div>
      <div class="flex gap-2">
        <Textarea
          :value="iframeSnippet"
          :rows="4"
          readonly
          class="flex-1"
          style="font-family: monospace; font-size: 12px"
        />
        <Button @click="copyText(iframeSnippet)">复制</Button>
      </div>
      <div class="mt-3 text-xs text-gray-400">
        提示：URL 支持 <code>?title=xxx</code> 覆盖标题、
        <code>?conversation=xxx</code> 恢复到指定会话。
      </div>
    </Modal>

    <!-- Dify-style app-type picker. Single-page: type tiles + form on the
         left, big preview on the right. Chatflow is a first-class primary
         tile alongside workflow — same DAG canvas, but the runtime keeps
         per-conversation memory + streams via ANSWER nodes. -->
    <AppPermissionsModal v-if="permissionsApp" v-model:open="permissionsOpen" presentation="drawer"
      :tenant-id="permissionsApp.tenantId"
      :app-id="permissionsApp.id" :app-name="permissionsApp.name" :api="client().agents" @saved="refresh" />
    <CreateAppModal
      v-model:open="showTypePicker"
      :allow="['chatbot', 'agent', 'workflow', 'chatflow', 'text-generator']"
      @create="onCreateApp"
    />

    <!-- Click-a-card design drawer. Drawer's built-in DrawerFlowDesigner /
         LogAnnotationPanel / MonitorPanel handle everything internally now —
         we just wire them via :api to the local fetch bag. -->
    <AppDesignDrawer
      v-model:open="drawerOpen"
      :app="drawerApp"
      :initial-graph-json="drawerGraphJson"
      :workflow-history="drawerWorkflowHistory"
      :api="studioApi"
      :api-base="apiBase"
      :chat-config="drawerChatConfig"
      :runtime-types="runtimeTypes"
      :models="
        llmModels.map((m) => ({
          id: m.id,
          label: `${m.providerName} · ${m.modelName}`,
          provider: m.providerName,
        }))
      "
      :tools="tools.map((t) => ({ ...t, category: t.category || (t.name.startsWith('connector__') ? 'Connector' : '插件'), label: t.label || (t.name.startsWith('connector__') ? t.name.split('__').slice(2).join(' / ') : t.name) }))"
      :knowledge-bases="datasets.map((d) => ({ id: d.id, name: d.name }))"
      :permissions-api="client().agents"
      @permissions-saved="refresh"
      @save="onDrawerSave"
      @preview="onDrawerPreview"
      @publish="onDrawerPublish"
      @restore="onDrawerRestore"
      @disable-version="onDrawerDisableVersion"
      @edit-info="onDrawerEditInfo"
      @export-dsl="onDrawerExportDsl"
      @duplicate="onDrawerDuplicate"
    />
  </div>
</template>

<style scoped>
.agent-apps-page { container: as-catalog / inline-size; }
.aa-controls { display: flex; align-items: center; gap: 10px; min-width: 0; margin-bottom: 8px; }
.aa-search { width: clamp(230px, 20cqi, 320px); }
.aa-layout { flex-wrap: nowrap; gap: 2px; }
.aa-layout button { padding: 0; height: 28px; }
.aa-title, .aa-model span, .aa-desc {
  display: block;
  white-space: nowrap;
  text-overflow: ellipsis;
  overflow: hidden;
}
.aa-menu { width: 30px; padding: 0; color: var(--muted-foreground); }
.aa-menu :deep(svg) { width: 18px; height: 18px; }
.aa-type { font-weight: 500; color: var(--as-highlight); }
.aa-type[data-mode='workflow'] { color: color-mix(in srgb, #9870ff 70%, var(--foreground)); }
.aa-strategy { display: flex; align-items: center; }
.aa-strategy::before { content: ''; margin: 0 8px 0 4px; height: 10px; border-left: 1px solid var(--input); }
.aa-desc { margin: 0 0 8px; line-height: 20px; color: var(--muted-foreground); font-size: 13px; }
.aa-runtime, .aa-model, .aa-rounds, .aa-status {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  line-height: 20px;
  font-size: 12px;
}
.aa-runtime { justify-content: space-between; color: var(--muted-foreground); gap: 12px; }
.aa-model svg, .aa-rounds { flex-shrink: 0; }
.aa-status::before {
  content: '';
  width: 7px;
  height: 7px;
  background: #e69c36;
  border-radius: 50%;
}
.aa-status.published::before { background: #19bd90; }
.aa-status.published { color: color-mix(in srgb, #15c194 56%, var(--foreground)); }
.aa-time { font-size: 12px; color: var(--muted-foreground); }
@container as-catalog (max-width: 790px) {
  .aa-toolbar { flex-direction: column-reverse; align-items: stretch; gap: 0; margin-bottom: 16px; }
  .aa-controls { margin-bottom: 0; }
  .aa-search { flex: 1; width: auto; }
}
@container as-catalog (max-width: 739px) {
  .aa-layout { display: none; }
}
@container as-catalog (max-width: 520px) {
  .as-page-subtitle, .as-page-logo { display: none; }
  .aa-controls { gap: 8px; }
  .aa-search { min-width: 0; }
}

/* Emoji picker for the agent icon */
.aa-emoji-btn {
  width: 32px;
  height: 32px;
  font-size: 18px;
  border: 1px solid transparent;
  border-radius: 8px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition:
    border-color 0.15s,
    transform 0.1s;
}
.aa-emoji-btn:hover {
  border-color: color-mix(in srgb, var(--primary) 30%, var(--border));
  transform: scale(1.05);
}
.aa-emoji-btn--on {
  border-color: var(--primary);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--primary) 15%, transparent);
}

/* Background color picker */
.aa-bg-btn {
  width: 28px;
  height: 28px;
  border: 2px solid transparent;
  border-radius: 6px;
  cursor: pointer;
  transition: border-color 0.15s;
}
.aa-bg-btn:hover {
  border-color: #9ca3af;
}
.aa-bg-btn--on {
  border-color: var(--primary);
}
</style>
