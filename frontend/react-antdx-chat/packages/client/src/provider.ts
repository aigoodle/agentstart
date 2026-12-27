import { normalizeMessageData } from '@agentstart/sdk/submission';
import { applyTaskCardEvent, parseTaskCardEvent, settleTaskCards, type TaskCard } from '@agentstart/sdk/task-cards';
import { AbstractChatProvider, XRequest } from '@ant-design/x-sdk';
import type {
  ChatProviderConfig,
  DefaultMessageInfo,
  SSEFields,
  TransformMessage,
  XModelMessage,
  XRequestOptions,
} from '@ant-design/x-sdk';
import { workflowWaitHint, humanInputMarkup, type WorkflowWaitReason } from './workflow-wait-hint';
import { buildBusDataInputs } from './host-bus-data';
import { buildPageContextInputs } from './host-page-context';
import { checkChatResponse, invocationFailure } from './chat-response';
import { createWorkflowFrames } from './application-stream';
import { getHostAuthHeaders, readHostSession } from './host-session-storage';
import { getHostContext, notifyHost } from './host-bridge';

/** 读取 iframe URL 查询参数，缺失/异常时返回 undefined */
function getUrlParam(name: string): string | undefined {
  try {
    return new URLSearchParams(window.location.search).get(name)?.trim() || undefined;
  } catch {
    return undefined;
  }
}

/**
 * 调试参数存储键：spring-agent-boot 的 ChatIframePanel 会把用户填写的
 * START 变量 / Agent 变量写到 localStorage[DEBUG_INPUTS_KEY]，每次发送前
 * 读出来铺到 inputs 顶层。URL 参数缺失时禁用，避免读到无关 key。
 */
const DEBUG_INPUTS_KEY = getUrlParam('debugInputsKey');
/**
 * spring-agent-boot 扩展调试参数 —— AppDesignDrawer 打开时把这些注入到
 * iframe URL：
 *   • appId       → X-App-Id 请求头（配合 Bearer 双保险；后端日志/devtools 眼见为实）
 *   • workflowId  → X-Workflow-Id 请求头（QA 想跑指定 workflow 版本时用）
 *   • debug       → X-Debug-Mode 请求头（true 强制路由到草稿，不管 apps.workflow_id）
 * 生产 chat 页 / 分享嵌入不传这些，走后端默认（Bearer + apps.workflow_id）。
 */
const HOST_APP_ID = getUrlParam('appId');
const HOST_APP_CODE =
  getUrlParam('appCode') ||
  (import.meta.env.VITE_AGENT_APP_CODE as string | undefined)?.trim() ||
  undefined;
const HOST_WORKFLOW_ID = getUrlParam('workflowId');
const HOST_ACCESS_MODE = getUrlParam('accessMode');
const HOST_TIMEOUT_MS = getUrlParam('timeoutMs');
export const CHAT_LABEL =
  getUrlParam('label') ||
  (import.meta.env.VITE_CHAT_LABEL as string | undefined) ||
  'AI 助手';

const API_BASE = '/chatapi/agent-start';
const PUBLIC_CHAT = `${API_BASE}/v1/chat/completions`;

export interface ChatTargetOptions {
  /** Default for this chat surface; explicit host appId/appCode and environment configuration take precedence. */
  defaultAppCode?: string;
}

function chatTarget(options: ChatTargetOptions = {}) {
  return {
    appId: HOST_APP_ID,
    appCode: HOST_APP_ID ? undefined : HOST_APP_CODE || options.defaultAppCode?.trim() || undefined,
  };
}

function chatEndpoint(options: ChatTargetOptions = {}): string {
  const { appId, appCode } = chatTarget(options);
  if (HOST_ACCESS_MODE === 'debug' && appId)
    return `${API_BASE}/console/apps/${encodeURIComponent(appId)}/debug/chat/completions`;
  if (appId) return `${API_BASE}/internal/apps/${encodeURIComponent(appId)}/chat/completions`;
  if (appCode) return `${API_BASE}/internal/apps/by-code/${encodeURIComponent(appCode)}/chat/completions`;
  return PUBLIC_CHAT;
}

const ENDPOINT = chatEndpoint();

export function chatInvocationTarget(options: ChatTargetOptions = {}) {
  return { endpoint: chatEndpoint(options), workflowId: HOST_ACCESS_MODE === 'debug' ? HOST_WORKFLOW_ID : undefined };
}

const USER_KEY = 'antd-react-chat:chat-user';

function resolveUser(): string {
  const fromEnv = (import.meta.env.VITE_CHAT_USER as string | undefined)?.trim();
  if (fromEnv) return fromEnv;
  try {
    const cached = window.localStorage.getItem(USER_KEY);
    if (cached) return cached;
    const generated = `chat-user-${Math.random().toString(36).slice(2, 10)}-${Date.now().toString(36)}`;
    window.localStorage.setItem(USER_KEY, generated);
    return generated;
  } catch {
    return 'chat-user-anonymous';
  }
}

/**
 * 读取 spring-agent-boot ChatIframePanel 写入的调试参数。
 *   - localStorage[debugInputsKey] = JSON `Record<varName, unknown>`
 *   - URL 未带 debugInputsKey → 返回 {}
 *   - 解析失败 → 返回 {}（避免脏数据阻塞会话）
 */
function readDebugInputs(): Record<string, unknown> {
  if (!DEBUG_INPUTS_KEY) return {};
  try {
    const raw = window.localStorage.getItem(DEBUG_INPUTS_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    // 过滤 undefined / null / '' —— 让 Chat 用变量默认值而不是空串
    const cleaned: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
      if (v === undefined || v === null) continue;
      if (typeof v === 'string' && v.trim() === '') continue;
      cleaned[k] = v;
    }
    return cleaned;
  } catch {
    return {};
  }
}

type ChatSSEChunk = Partial<Record<SSEFields, string>>;

function createChatFrames(_url: string, headers: Headers) {
  const type = headers.get('Content-Type')?.split(';')[0].trim().toLowerCase();
  if (type === 'text/event-stream') return createWorkflowFrames();
  // XRequest delegates JSON responses to the same transformer when one is supplied.
  if (type !== 'application/json') throw new Error('聊天响应格式不受支持。');
  let body = '';
  return new TransformStream<string, ChatSSEChunk>({
    transform(chunk) { body += chunk; },
    flush(controller) {
      const payload = JSON.parse(body);
      if (payload?.success === false) throw new Error(payload.message || '请求失败。');
      const answer = payload?.choices?.[0]?.message?.content ?? payload?.answer;
      if (typeof answer === 'string')
        controller.enqueue({ event: 'message', data: JSON.stringify({ answer, conversation_id: payload.conversation_id }) });
      else if (typeof payload?.data === 'string') controller.enqueue(payload);
      else controller.enqueue({ event: 'message', data: body });
    },
  });
}

export interface ChatInput {
  /** Limit retry context to the original user turn. */
  retryMessages?: XModelMessage[];
  query?: string;
  inputs?: Record<string, unknown>;
  response_mode?: 'streaming' | 'blocking';
  user?: string;
  conversation_id?: string;
  files?: unknown[];
  auto_generate_name?: boolean;
  messages?: XModelMessage[];
  /**
   * spring-agent-boot 扩展 —— 显式路由目标。Chat 官方无此字段，后端
   * ChatController 会把它们和 X-App-Id / X-Workflow-Id / X-Debug-Mode 头合并。
   */
  app_id?: string;
  workflow_id?: string;
  debug?: boolean;
  /** spring-agent-start extension: active Agent run deadline. */
  timeout_ms?: number;
  model?: string;
  stream?: boolean;
  data?: Record<string, unknown>;
}

interface ChatProviderOptions {
  conversationKey: string;
  endpoint: string;
  getConversationId: () => string;
  setConversationId: (id: string) => void;
}

// 新会话首次响应结束（Chat 已生成会话标题）时的通知机制，
// 供侧栏订阅以重新拉取会话列表 / 刷新标题。
export interface ChatConversationCreatedEvent {
  /** useXChat 使用的本地会话 key（新建会话时为时间戳，非 UUID） */
  conversationKey: string;
  /** Chat 服务端真实会话 ID */
  conversationId: string;
}

type ChatConversationCreatedListener = (event: ChatConversationCreatedEvent & { endpoint: string }) => void;

const conversationCreatedListeners = new Set<ChatConversationCreatedListener>();

export interface AgentApprovalRequiredEvent {
  conversationKey: string;
  runId: string;
  conversationId?: string;
  approvalId: string;
  toolName: string;
  toolInput: string;
}

export interface AgentResumeResponse {
  runId: string;
  conversationId?: string;
  status: 'COMPLETED' | 'AWAITING_APPROVAL' | 'FAILED' | 'MAX_ITERATIONS';
  text?: string;
  error?: string;
  pendingApproval?: { approvalId: string; toolName: string; toolInput: string };
}

type AgentApprovalRequiredListener = (event: AgentApprovalRequiredEvent & { endpoint: string }) => void;
const approvalRequiredListeners = new Set<AgentApprovalRequiredListener>();

export function onAgentApprovalRequired(
  listener: (event: AgentApprovalRequiredEvent) => void,
  options: ChatTargetOptions = {},
): () => void {
  const endpoint = chatEndpoint(options);
  const scopedListener: AgentApprovalRequiredListener = event => {
    if (event.endpoint === endpoint) listener(event);
  };
  approvalRequiredListeners.add(scopedListener);
  return () => approvalRequiredListeners.delete(scopedListener);
}

function emitAgentApprovalRequired(event: AgentApprovalRequiredEvent, endpoint: string): void {
  approvalRequiredListeners.forEach((listener) => listener({ ...event, endpoint }));
  notifyHost('agent:approval-required', event);
}

export async function resolveAgentApproval(
  event: AgentApprovalRequiredEvent,
  decision: 'APPROVE' | 'DENY',
): Promise<AgentResumeResponse> {
  const response = await fetch(
    `${API_BASE}/agent-runs/${encodeURIComponent(event.runId)}/resume`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        ...getHostAuthHeaders(),
      },
      body: JSON.stringify({ approvalId: event.approvalId, decision }),
    },
  );
  if (!response.ok) throw new Error(`${response.status} ${response.statusText}`);
  const envelope = (await response.json()) as { code?: string; message?: string; data?: unknown };
  if (envelope.code && envelope.code !== 'ok') {
    throw new Error(envelope.message ?? envelope.code);
  }
  notifyHost('agent:approval-resolved', { ...event, decision });
  return envelope.data as AgentResumeResponse;
}

/** The access token is a capability issued for this interaction; never persist it locally. */
export async function requestHumanInteraction<T>(accessToken: string, values?: Record<string, unknown>, signal?: AbortSignal): Promise<T> {
  const response = await fetch(`${API_BASE}/public/human-interactions/${encodeURIComponent(accessToken)}${values ? '/submit' : ''}`, {
    method: values ? 'POST' : 'GET',
    headers: { Accept: 'application/json', ...getHostAuthHeaders(), ...(values ? { 'Content-Type': 'application/json' } : {}) },
    ...(values ? { body: JSON.stringify({ values }) } : {}),
    signal,
  });
  if (!response.ok) throw new Error(`请求失败（${response.status}），请重试。`);
  const envelope = await response.json();
  if (envelope.code && envelope.code !== 'ok') throw new Error(envelope.message || '操作失败，请重试。');
  if (!envelope.data) throw new Error('服务器未返回处理结果，请重试。');
  return envelope.data as T;
}

export function onChatConversationCreated(
  listener: (event: ChatConversationCreatedEvent) => void,
  options: ChatTargetOptions = {},
): () => void {
  const endpoint = chatEndpoint(options);
  const scopedListener: ChatConversationCreatedListener = event => {
    if (event.endpoint === endpoint) listener(event);
  };
  conversationCreatedListeners.add(scopedListener);
  return () => {
    conversationCreatedListeners.delete(scopedListener);
  };
}

function emitChatConversationCreated(event: ChatConversationCreatedEvent & { endpoint: string }): void {
  conversationCreatedListeners.forEach((listener) => {
    try {
      listener(event);
    } catch (err) {
      console.warn('[Chat] onChatConversationCreated 监听器异常', err);
    }
  });
}

class ChatProvider extends AbstractChatProvider<XModelMessage, ChatInput, ChatSSEChunk> {
  private readonly conversationKey: string;
  private readonly endpoint: string;
  private readonly getConversationId: () => string;
  private readonly setConversationId: (id: string) => void;
  /** 仅在新建会话首次响应结束时通知一次 */
  private notifiedConversationCreated = false;
  private streamFailed = false;

  constructor(
    config: ChatProviderConfig<ChatInput, ChatSSEChunk, XModelMessage>,
    options: ChatProviderOptions,
  ) {
    super(config);
    this.conversationKey = options.conversationKey;
    this.endpoint = options.endpoint;
    this.getConversationId = options.getConversationId;
    this.setConversationId = options.setConversationId;
  }

  /**
   * 新建会话首次响应结束时通知一次：此时 Chat 已落地会话并生成标题。
   * 仅对本地 key（非 UUID）的新会话触发，已存在会话（UUID key）不重复通知。
   */
  private maybeNotifyConversationCreated(): void {
    if (this.notifiedConversationCreated) return;
    if (isServerConversationId(this.conversationKey)) return;
    const conversationId = this.getConversationId();
    if (!conversationId) return;
    this.notifiedConversationCreated = true;
    emitChatConversationCreated({
      conversationKey: this.conversationKey,
      conversationId,
      endpoint: this.endpoint,
    });
  }

  transformParams(
    requestParams: Partial<ChatInput>,
    options: XRequestOptions<ChatInput, ChatSSEChunk, XModelMessage>,
  ): ChatInput {
    this.streamFailed = false;
    // useXChat 会先通过 transformLocalMessage 把本次用户消息写入内部 store，
    // 再调用 transformParams。新版 @ant-design/x-sdk 不保证此时仍把 messages
    // 原样放在 requestParams 中；OpenAIChatProvider 的标准实现同样从
    // getMessages() 读取完整会话。保留 requestParams 作为初始化时序的兜底。
    const storedMessages = this.getMessages?.() ?? [];
    const messages = requestParams.retryMessages ??
      (storedMessages.length > 0 ? storedMessages : (requestParams.messages ?? []));
    const conversationId = this.getConversationId();
    // 每次请求读取最新宿主上下文；业务资料进入 data，token 仅用于认证头。
    const session = readHostSession();
    const sessionInputs = session
      ? {
          app_name: session.app_name,
          nickName: session.nickName,
          path: session.path,
          platform: session.platform,
          user_id: session.user_id,
        }
      : {};
    // AI 上下文合并槽 (bus_data): 各业务模块的数据 + 字段说明 (desc) 一起投喂给 Chat.
    // 与 sessionInputs 平级铺到 inputs 顶层, 见 host-bus-data.ts.
    const busDataInputs = buildBusDataInputs();
    // 当前活跃页面协议：字段定义、实时值、可调用的回写工具。
    const pageContextInputs = buildPageContextInputs();
    // 调试参数：spring-agent-boot 的 ChatIframePanel 用户填写的 START 变量。
    // 每次请求都重新读一遍 localStorage，用户改一个字段即时生效，无需刷 iframe。
    const debugInputs = readDebugInputs();
    if (requestParams.inputs?.configRevision && requestParams.inputs.parameters) {
      for (const name of Object.keys(requestParams.inputs.parameters)) delete debugInputs[name];
    }
    return {
      ...(options?.params ?? {}),
      model: 'spring-agent',
      messages: messages.map(({ role, content }) => ({ role, content })),
      stream: true,
      data: {
        ...sessionInputs,
        ...(getHostContext()?.route ? { route: JSON.stringify(getHostContext()!.route) } : {}),
        ...busDataInputs,
        ...pageContextInputs,
        ...debugInputs,
        ...(requestParams.inputs ?? {}),
      },
      conversation_id: conversationId || '',
      ...(requestParams.timeout_ms != null
        ? { timeout_ms: requestParams.timeout_ms }
        : HOST_TIMEOUT_MS && Number.isFinite(Number(HOST_TIMEOUT_MS))
          ? { timeout_ms: Math.max(1, Number(HOST_TIMEOUT_MS)) }
          : {}),
      ...(HOST_WORKFLOW_ID ? { workflow_id: HOST_WORKFLOW_ID } : {}),
    };
  }

  transformLocalMessage(requestParams: Partial<ChatInput>): XModelMessage[] {
    return requestParams.messages ?? [];
  }

  transformMessage(info: TransformMessage<XModelMessage, ChatSSEChunk>): XModelMessage {
    const { originMessage, chunk } = info;
    const previousContent =
      typeof originMessage?.content === 'string' ? originMessage.content : '';
    let taskCards: TaskCard[] | undefined = originMessage?.taskCards;
    let generatingFile = originMessage?.generatingFile === true && info.status === 'updating';
    const reply = (content = previousContent): XModelMessage => ({
      role: 'assistant', content, ...(taskCards?.length ? { taskCards } : {}), ...(generatingFile ? { generatingFile } : {}),
    });

    // The SDK calls once more with no chunk when the HTTP stream closes.
    // A successful transport can still contain only whitespace or lifecycle events.
    if (info.status === 'success' && !chunk) {
      this.maybeNotifyConversationCreated();
      taskCards = settleTaskCards(taskCards, 'interrupted');
      return reply(previousContent.trim() || taskCards?.length ? previousContent : '服务似乎没有答复，请稍后再试。');
    }

    const rawData = chunk?.data;
    if (!rawData || rawData.trim() === '' || rawData.trim() === '[DONE]') {
      return reply();
    }

    try {
      const evt = JSON.parse(rawData) as {
        event?: string;
        answer?: string;
        conversation_id?: string;
        message?: string;
        message_id?: string;
        task_id?: string;
        workflow_run_id?: string;
        workItemId?: string;
        code?: string;
        status?: number | string;
        error?: string | { message?: string };
        outputs?: { answer?: string };
        reasons?: WorkflowWaitReason[];
        choices?: Array<{
          delta?: { role?: string; content?: string };
          finish_reason?: string | null;
        }>;
        data?: {
          conversation_id?: string;
          answer?: string;
          run_id?: string;
          workItemId?: string;
          approval?: {
            approvalId?: string;
            toolName?: string;
            toolInput?: string;
          };
          reasons?: WorkflowWaitReason[];
          status?: string;
          error?: string | { message?: string };
          outputs?: { answer?: string };
        };
      };

      // Public SSE carries errors in a data-only envelope. Internal events retain their names.
      const eventName = this.endpoint === PUBLIC_CHAT && evt.error ? 'error'
        : chunk?.event && chunk.event !== 'message' ? chunk.event : evt.event ?? chunk?.event;
      // 聊天主流事件携带 conversation_id 时落地；TTS / ping 自己的会话上下文跳过
      const cid = evt.conversation_id ?? evt.data?.conversation_id;
      if (cid && eventName !== 'tts_message' && eventName !== 'tts_message_end' && eventName !== 'ping')
        this.setConversationId(cid);
      if (eventName === 'artifact_progress') {
        generatingFile = (evt.data?.status ?? evt.status) === 'generating';
        return reply();
      }
      // A card belongs to the current assistant turn, even when the stream
      // interleaves text, multiple nodes and the final workflow answer.
      if (eventName === 'task_card' || eventName === 'task_status') {
        const task = parseTaskCardEvent(eventName, evt.data ?? evt);
        if (task) taskCards = applyTaskCardEvent(taskCards, task);
        return reply();
      }
      const openAIDelta = evt.choices?.[0]?.delta?.content;
      if (openAIDelta) return reply(previousContent + openAIDelta);

      // iframe 宿主的执行过程面板需要消费原始工作流事件。聊天正文只处理
      // 文本事件，但节点事件也必须经 host bridge 转发，否则时间线会一直为空。
      if (eventName && [
        'workflow_started', 'node_started', 'node_finished', 'node_progress',
        'workflow_finished', 'chat_finished', 'message', 'agent_message',
        'answer_delta', 'message_replace', 'error',
      ].includes(eventName)) {
        const nested = evt.data && typeof evt.data === 'object' ? evt.data : {};
        notifyHost('workflow:trace', {
          event: eventName,
          data: { ...evt, ...nested },
        });
      }

      switch (eventName) {
        case 'node_progress': {
          if (taskCards?.length) return reply();
          if (!previousContent) {
            const progress = evt.data as { message?: string; status?: string } | undefined;
            const status = String(progress?.status ?? evt.status ?? '').toUpperCase();
            if (!['QUEUED', 'RUNNING', 'SUBMITTING', 'WAITING', 'STORING'].includes(status))
              return reply('');
            const label = progress?.message || evt.message;
            return { ...reply(''), progress: typeof label === 'string' && label ? label.slice(0, 200) : '工作流任务处理中…' };
          }
          return reply();
        }
        case 'message':
        case 'agent_message':
          return reply(previousContent + (evt.answer ?? ''));
        case 'message_replace':
          return reply(evt.answer ?? '');
        case 'message_end':
        case 'chat_finished':
        case 'workflow_finished': {
          generatingFile = false;
          this.maybeNotifyConversationCreated();
          const status = String(evt.status ?? evt.data?.status ?? '').toLowerCase();
          const error = evt.error ?? evt.data?.error;
          if (status === 'failed' || error) {
            taskCards = settleTaskCards(taskCards, 'failed');
            if (this.streamFailed) return reply();
            this.streamFailed = true;
            const detail = typeof error === 'string' ? error : error?.message;
            return reply(`${previousContent}\n\n请求失败：${detail || evt.message || '工作流执行失败'}`.trim());
          }
          taskCards = settleTaskCards(taskCards, status === 'cancelled' ? 'cancelled' : status === 'waiting' ? 'interrupted' : 'completed');
          const answer = evt.outputs?.answer ?? evt.data?.outputs?.answer;
          if (previousContent.trim() || answer == null) return reply();
          return reply(typeof answer === 'string' ? answer : JSON.stringify(answer));
        }
        case 'human_input_required': {
          const reasons: WorkflowWaitReason[] = evt.data?.reasons ?? evt.reasons ?? [];
          const forms = reasons.map(reason => humanInputMarkup(reason, cid) || workflowWaitHint(reason));
          return reply(`${previousContent}\n\n${forms.length ? forms.join('\n\n') : workflowWaitHint()}`);
        }
        case 'organization_task': {
          const work = evt.data?.workItemId ?? evt.workItemId;
          const target = '#/organization?view=inbox' + (work ? '&workItem=' + encodeURIComponent(work).replaceAll(')', '%29') : '');
          return reply(previousContent + '\n\n> 流程正在等待协作任务完成。[查看组织待办](' + target + ')');
        }
        case 'workflow_paused': {
          // 已经在上面写入 conversation_id；这里只追加占位提示（如果之前没有内容）
          return reply(previousContent || '> 工作流已暂停，正在等待处理。');
        }
        case 'agent_approval_required': {
          const approval = evt.data?.approval;
          const runId = evt.data?.run_id;
          if (runId && approval?.approvalId && approval.toolName) {
            emitAgentApprovalRequired({
              conversationKey: this.conversationKey,
              runId,
              conversationId: cid,
              approvalId: approval.approvalId,
              toolName: approval.toolName,
              toolInput: approval.toolInput ?? '{}',
            }, this.endpoint);
            const hint = `\n\n> Agent 请求执行工具 **${approval.toolName}**，正在等待人工审批。`;
            return reply(previousContent + hint);
          }
          return reply();
        }
        case 'error': {
          generatingFile = false;
          taskCards = settleTaskCards(taskCards, 'failed');
          if (this.streamFailed) return reply();
          this.streamFailed = true;
          const detail = typeof evt.error === 'string' ? evt.error : evt.error?.message;
          const msg = invocationFailure(this.endpoint, evt) || evt.message || detail || `Chat 流式响应错误 (${evt.code ?? evt.status ?? 'unknown'})`;
          return reply(`${previousContent}\n\n请求失败：${msg}`.trim());
        }
        default:
          // ping / workflow_started / node_started / node_finished
          // / tts_message / tts_message_end / message_file 等事件不影响文本内容
          return reply();
      }
    } catch (error) {
      if (chunk?.event === 'task_card' || chunk?.event === 'task_status' || chunk?.event === 'artifact_progress') return reply();
      console.error('Chat transformMessage parse error', error);
      return reply(`${previousContent}\n\n响应数据解析失败，请重试。`.trim());
    }
  }
}

interface ProviderCacheEntry {
  provider: ChatProvider;
  conversationId: string;
}

const providerCaches = new Map<string, ProviderCacheEntry>();

const SERVER_CONVERSATION_ID_RE = /^(?:[1-9][0-9]{17,18}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;

/** 会话 key 是否为 Chat 服务端会话 ID（雪花 ID 或旧 UUID），用于区分本地引导项与真实会话 */
export function isServerConversationId(conversationKey: string): boolean {
  return SERVER_CONVERSATION_ID_RE.test(conversationKey);
}

/** The SDK message store and request cache must use the same application scope. */
export function getChatSessionKey(conversationKey: string, options: ChatTargetOptions = {}): string {
  return JSON.stringify([chatEndpoint(options), conversationKey]);
}

export function providerFactory(conversationKey: string, options: ChatTargetOptions = {}): ChatProvider {
  const endpoint = chatEndpoint(options);
  const cacheKey = getChatSessionKey(conversationKey, options);
  const cached = providerCaches.get(cacheKey);
  if (cached) return cached.provider;

  // 若 conversationKey 是雪花 ID 或旧 UUID，则视为 Chat 已存在会话 ID，预置进去以续聊
  const initialConversationId = SERVER_CONVERSATION_ID_RE.test(conversationKey) ? conversationKey : '';
  const entry: ProviderCacheEntry = {
    conversationId: initialConversationId,
    provider: undefined as unknown as ChatProvider,
  };

  const provider = new ChatProvider(
    {
      request: XRequest<ChatInput, ChatSSEChunk>(endpoint, {
        manual: true,
        transformStream: createChatFrames,
        middlewares: {
          onResponse: response => checkChatResponse(response, endpoint),
          onRequest: async (url, requestOptions) => {
            const headers = new Headers(requestOptions.headers as HeadersInit);
            headers.delete('Authorization');
            const authorization = getHostAuthHeaders().Authorization;
            if (authorization) headers.set('Authorization', authorization);
            return [url, { ...requestOptions, headers: Object.fromEntries(headers.entries()) }];
          },
        },
        headers: {
          'Content-Type': 'application/json',
          ...(HOST_ACCESS_MODE === 'debug' && HOST_WORKFLOW_ID
            ? { 'X-Workflow-Id': HOST_WORKFLOW_ID }
            : {}),
          // 宿主项目登录态: Authorization = "Bearer <jwt>"
          // 与主项目 axios 拦截器同一契约, 后端自研网关直接读。
          // 请求中间件会在每次发送时刷新认证头，避免沿用过期 token。
          ...getHostAuthHeaders(),
        },
        // response_mode 由 transformParams 注入
      }),
    },
    {
      conversationKey,
      endpoint,
      getConversationId: () => entry.conversationId,
      setConversationId: (id: string) => {
        entry.conversationId = id;
      },
    },
  );

  entry.provider = provider;
  providerCaches.set(cacheKey, entry);
  return provider;
}

export function clearProvider(conversationKey: string, options: ChatTargetOptions = {}): void {
  providerCaches.delete(getChatSessionKey(conversationKey, options));
}

// =====================================================================
//  文件上传：POST /chatapi/agent-start/files/upload
// =====================================================================

export interface ChatUploadedFile {
  id: string;
  name: string;
  size: number;
  extension: string;
  mime_type: string;
  created_by: number | string;
  created_at: number;
}

export type ChatFileType = 'document' | 'image' | 'audio' | 'video' | 'custom';

export type ChatFileRef =
  | { type: ChatFileType; transfer_method: 'remote_url'; url: string }
  | { type: ChatFileType; transfer_method: 'local_file'; upload_file_id: string };

const IMAGE_EXT = ['png', 'jpg', 'jpeg', 'webp', 'gif', 'svg'];
const AUDIO_EXT = ['mp3', 'm4a', 'wav', 'webm', 'mpga'];
const VIDEO_EXT = ['mp4', 'mov', 'mpeg', 'webm'];
const DOC_EXT = [
  'txt', 'md', 'markdown', 'mdx', 'pdf', 'html', 'xlsx', 'xls', 'vtt',
  'properties', 'doc', 'docx', 'csv', 'eml', 'msg', 'pptx', 'ppt', 'xml', 'epub',
];

export function inferChatFileType(meta: Pick<ChatUploadedFile, 'extension' | 'mime_type'>): ChatFileType {
  const ext = (meta.extension || '').toLowerCase().replace(/^\./, '');
  const mime = (meta.mime_type || '').toLowerCase();
  if (mime.startsWith('image/') || IMAGE_EXT.includes(ext)) return 'image';
  if (mime.startsWith('audio/') || AUDIO_EXT.includes(ext)) return 'audio';
  if (mime.startsWith('video/') || VIDEO_EXT.includes(ext)) return 'video';
  if (DOC_EXT.includes(ext)) return 'document';
  return 'custom';
}

export function toLocalFileRef(
  uploaded: ChatUploadedFile,
  type?: ChatFileType,
): ChatFileRef {
  return {
    type: type ?? inferChatFileType(uploaded),
    transfer_method: 'local_file',
    upload_file_id: uploaded.id,
  };
}

export function toRemoteFileRef(url: string, type: ChatFileType = 'image'): ChatFileRef {
  return { type, transfer_method: 'remote_url', url };
}

// =====================================================================
//  标准会话历史 API（spring-agent-start completion + web）
// =====================================================================

interface ApiEnvelope<T> {
  code?: string;
  message?: string;
  data?: T;
}

export interface ChatConversation {
  conversationId: string;
  name?: string | null;
  userId?: string | null;
  firstMessage?: string | null;
  updatedAt?: string | null;
  pinned?: boolean;
}

export interface ChatHistoryMessage {
  role?: 'SYSTEM' | 'USER' | 'ASSISTANT' | 'TOOL' | string | null;
  content?: string | null;
  submission?: unknown;
  data?: unknown;
}

function requireChatTarget(options: ChatTargetOptions) {
  const target = chatTarget(options);
  if (target.appId || target.appCode) return target;
  throw new Error('缺少 appId 或 appCode，无法加载聊天记录');
}

async function readApiData<T>(response: Response, action: string): Promise<T> {
  const raw = await response.text();
  let envelope: ApiEnvelope<T> | undefined;
  try {
    envelope = raw ? (JSON.parse(raw) as ApiEnvelope<T>) : undefined;
  } catch {
    // 后续统一生成包含原始响应的错误。
  }
  if (!response.ok || !envelope || (envelope.code && envelope.code !== 'ok')) {
    throw new Error(
      `${action}失败 (${response.status}): ${envelope?.message || raw || response.statusText}`,
    );
  }
  return envelope.data as T;
}

export async function listChatConversations(
  options: ChatTargetOptions & { limit?: number; signal?: AbortSignal } = {},
): Promise<ChatConversation[]> {
  const { appId, appCode } = requireChatTarget(options);
  const url = appId ? `${API_BASE}/conversations` : `${API_BASE}/internal/apps/by-code/${encodeURIComponent(appCode!)}/conversations`;
  const response = await fetch(url, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'application/json',
      ...getHostAuthHeaders(),
    },
    body: JSON.stringify({ ...(appId ? { appId } : {}), limit: options.limit ?? 50 }),
    signal: options.signal,
  });
  return readApiData<ChatConversation[]>(response, '会话列表加载');
}

export async function deleteChatConversation(
  conversationId: string,
  options: ChatTargetOptions & { signal?: AbortSignal } = {},
): Promise<void> {
  const { appId, appCode } = requireChatTarget(options);
  const path = appId ? `/apps/${encodeURIComponent(appId)}` : `/internal/apps/by-code/${encodeURIComponent(appCode!)}`;
  const response = await fetch(
    `${API_BASE}${path}/conversations/${encodeURIComponent(conversationId)}`,
    {
      method: 'DELETE',
      headers: { Accept: 'application/json', ...getHostAuthHeaders() },
      signal: options.signal,
    },
  );
  await readApiData<null>(response, '删除会话');
}

function delay(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Aborted', 'AbortError'));
      return;
    }
    const timer = setTimeout(resolve, ms);
    signal?.addEventListener(
      'abort',
      () => {
        clearTimeout(timer);
        reject(new DOMException('Aborted', 'AbortError'));
      },
      { once: true },
    );
  });
}

/**
 * 读取指定会话当前的标题（name）。Chat 在首次响应后异步生成标题，
 * 这里轮询会话列表若干次，直到拿到非空标题或重试用尽。
 */
export async function getChatConversationName(
  conversationId: string,
  options: ChatTargetOptions & { retries?: number; delayMs?: number; signal?: AbortSignal } = {},
): Promise<string | null> {
  const retries = Math.max(1, options.retries ?? 3);
  for (let attempt = 0; attempt < retries; attempt += 1) {
    const conversations = await listChatConversations({
      defaultAppCode: options.defaultAppCode,
      limit: 100,
      signal: options.signal,
    });
    const name = conversations.find((c) => c.conversationId === conversationId)?.name?.trim();
    if (name) return name;
    if (attempt < retries - 1) await delay(options.delayMs ?? 800, options.signal);
  }
  return null;
}

// =====================================================================
//  会话历史消息：POST /chat/conversations/{appId}/{conversationId}/messages
// =====================================================================
export async function loadChatHistory(
  conversationKey: string,
  options: ChatTargetOptions & { limit?: number; signal?: AbortSignal } = {},
): Promise<DefaultMessageInfo<XModelMessage>[] | null> {
  if (!isServerConversationId(conversationKey)) return null;
  const { appId, appCode } = requireChatTarget(options);
  const url = appId ? `${API_BASE}/conversations/messages` : `${API_BASE}/internal/apps/by-code/${encodeURIComponent(appCode!)}/conversations/${encodeURIComponent(conversationKey)}/messages`;
  const response = await fetch(
    url,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        ...getHostAuthHeaders(),
      },
      body: JSON.stringify({
        ...(appId ? { appId, conversationId: conversationKey } : {}),
        limit: options.limit ?? 100,
      }),
      signal: options.signal,
    },
  );
  const messages = await readApiData<ChatHistoryMessage[]>(response, '历史消息加载');
  return messages
    .filter((item) => item.content != null && item.role !== 'SYSTEM')
    .map((item, index) => ({
      id: `${conversationKey}-${index}`,
      message: {
        role: item.role === 'USER' ? 'user' : 'assistant',
        content: item.content ?? '',
        data: normalizeMessageData(item.data ?? item.submission),
      },
      status: 'success' as const,
    }));
}

export async function uploadChatFile(file: File, user?: string): Promise<ChatUploadedFile> {
  const fd = new FormData();
  fd.append('file', file);
  fd.append('user', user ?? resolveUser());

  const resp = await fetch(`${API_BASE}/files/upload`, {
    method: 'POST',
    headers: getHostAuthHeaders(),
    body: fd,
  });

  if (!resp.ok) {
    let detail = '';
    try {
      detail = await resp.text();
    } catch {
      /* noop */
    }
    throw new Error(`Chat 上传失败 (${resp.status}): ${detail || resp.statusText}`);
  }
  return (await resp.json()) as ChatUploadedFile;
}

/** Isolated structured-writing call; authentication and app routing match the chat gateway. */
export async function generateWorkspaceText({ prompt, signal }: { prompt: string; signal: AbortSignal }): Promise<string> {
  if (!prompt.trim() || prompt.length > 160000) throw new Error('创作资料过长，请精简总纲、人物设定或现有剧本后重试。');
  const controller = new AbortController();
  const abort = () => controller.abort(signal.reason);
  if (signal.aborted) abort();
  else signal.addEventListener('abort', abort, { once: true });
  const timeout = setTimeout(() => controller.abort(new DOMException('生成超时，已保留完成的草稿，请重试当前步骤。', 'TimeoutError')), 240000);
  try {
    const response = await fetch(ENDPOINT, {
      method: 'POST', signal: controller.signal,
      headers: { 'Content-Type': 'application/json', ...getHostAuthHeaders(),
        ...(HOST_ACCESS_MODE === 'debug' && HOST_WORKFLOW_ID ? { 'X-Workflow-Id': HOST_WORKFLOW_ID } : {}) },
      body: JSON.stringify({ model: 'spring-agent', stream: false,
        messages: [{ role: 'user', content: prompt }], data: { workspace_capability: 'structured-screenwriting' },
        ...(HOST_WORKFLOW_ID ? { workflow_id: HOST_WORKFLOW_ID } : {}), timeout_ms: 240000 }),
    });
    await checkChatResponse(response);
    const body = await response.json();
    const content = body?.choices?.[0]?.message?.content;
    if (typeof content !== 'string' || !content.trim()) throw new Error(body?.error?.message || '智能体未返回有效文本，请确认应用已配置文本生成模型。');
    return content;
  } finally {
    clearTimeout(timeout);
    signal.removeEventListener('abort', abort);
  }
}
