<script setup lang="ts">
import CollapsibleSection from '../../ui/components/CollapsibleSection.vue';
import UiNotice from '../../ui/components/InlineNotice.vue';
import { Drawer as ShadcnDrawer } from '../../ui/components/Drawer';
import { ShadcnBoolean as AsShadcnBoolean } from '../../ui/components/ShadcnBoolean';

import { ShadcnSelect as AsShadcnSelect } from '../../ui/components/ShadcnSelect';
import { Button as AsShadcnButton } from '../../ui/shadcn/button';
import { Textarea as AsShadcnTextarea } from '../../ui/shadcn/textarea';
import { Input as AsShadcnInput } from '../../ui/shadcn/input';

import { computed, nextTick, ref, watch } from 'vue';
import { useResizeObserver } from '@vueuse/core';

import type { AgentStartClient } from '../../client';
import { Button, Modal } from '../../ui';
import type {
  ChannelConnection,
  ChannelConversation,
  ChannelConversationSummary,
  ChannelDefinition,
  ChannelEvent,
  ChannelAttachment,
} from '../types';
import ChannelIcon from './ChannelIcon.vue';
import ChannelChatMessage from './ChannelChatMessage.vue';
import ChannelPagination from './ChannelPagination.vue';
import ChannelConversationMessages from './ChannelConversationMessages.vue';
import { avatarInitial, messageName, messageKind, chatEntries, messageTime, messageTimestamp, formatChannelTime } from '../channel-chat';

const props = withDefaults(
  defineProps<{
    open: boolean;
    channel?: ChannelDefinition;
    /** 当前通道下的账号连接，用于筛选 */
    connections: ChannelConnection[];
    /** 父级加载的全量消息，抽屉内按通道过滤展示 */
    events: ChannelEvent[];
    autoRefresh?: boolean;
    client: AgentStartClient;
    tenantId?: string;
  }>(),
  { autoRefresh: true },
);

const emit = defineEmits<{
  (e: 'update:open', v: boolean): void;
  (e: 'update:autoRefresh', v: boolean): void;
  (e: 'refresh'): void;
  (e: 'eventsChanged'): void;
}>();

const connectionFilter = ref('');
const queuePage = ref(1);
const queuePageSize = ref(10);
const queueTotal = ref(0);
const queueLastMessages = ref<ChannelEvent[]>([]);
const expandedConversations = ref(new Set<string>());
const expandedDetails = ref(new Set<string>());
const conversationRefreshKey = ref(0);
const queuePendingChanges = ref(false);
const queueViewport = ref<HTMLElement>();
let queueReloadRequested = false;
const messagePage = ref(1);
const messagePageSize = ref(20);
const messageTotal = ref(0);
const pageReferences = ref<ChannelEvent[]>([]);
const directionFilter = ref('');
const sendKindFilter = ref('');
const selectedConnectionId = ref('');
const selectedContact = ref('');
const cursorTimeline = computed(() => typeof props.client.channels.timelineChannelEvents === 'function');
const serverPaging = computed(() => typeof props.client.channels.numberedChannelEvents === 'function');
const messageQueue = computed(() => typeof props.client.channels.messageChannelConversations === 'function');
const queuePaging = computed(() => messageQueue.value || typeof props.client.channels.numberedChannelConversations === 'function');
const platformKey = computed(() =>
  String(props.channel?.metadata?.platformId ?? props.channel?.channelId ?? '').toLowerCase(),
);
const supportsDeliveryReceipts = computed(
  () => props.channel?.capabilities?.deliveryReceipts === true,
);
const handoffOpen = ref(false);
const handoffTarget = ref<ChannelEvent>();
const handoffNote = ref('等待客服处理');
const handoffSaving = ref(false);
const handoffError = ref('');
const replyOpen = ref(false);
const replyTarget = ref<ChannelEvent>();
const replyContent = ref('');
const replySaving = ref(false);
const replyError = ref('');
const replyIdempotencyKey = ref('');
const replyAttachmentType = ref<'IMAGE' | 'AUDIO' | 'VIDEO' | 'FILE'>('IMAGE');
const replyAttachmentUrl = ref('');
const activeView = ref<'conversations' | 'messages'>('messages');
type QueueRow = Partial<ChannelConversation> & Pick<ChannelConversation, 'id' | 'provider' | 'channelId' | 'connectionId' | 'conversationId' | 'accountId'> & {
  message?: ChannelEvent; aggregate?: ChannelConversation;
};
const conversations = ref<QueueRow[]>([]);
const conversationSummary = ref<ChannelConversationSummary>();
const conversationsLoading = ref(false);
const conversationsLoadingMore = ref(false);
const conversationNextCursor = ref<string>();
const conversationHasMore = ref(false);
const selectedConversationId = ref('');
const conversationError = ref('');
const timelineEvents = ref<ChannelEvent[]>([]);
const timelineLoading = ref(false);
const timelineLoadingMore = ref(false);
const timelineNextCursor = ref<string>();
const timelineHasMore = ref(false);
const timelineError = ref('');
const chatViewport = ref<HTMLElement>();
const nearChatBottom = ref(true);
let loadingHistory = false;
let refreshingTimeline = false;
const assignmentGroup = ref('');
const noteOpen = ref(false);
const noteTarget = ref<ChannelConversation>();
const noteContent = ref('');
const noteSaving = ref(false);
let conversationRequestGeneration = 0;
let timelineRequestGeneration = 0;

watch(
  () => [props.open, props.channel?.provider, props.channel?.channelId] as const,
  ([open, provider, channelId], previous) => {
    const channelChanged = !previous || provider !== previous[1] || channelId !== previous[2];
    if (channelChanged) {
      connectionFilter.value = '';
      selectedConversationId.value = '';
      selectedConnectionId.value = '';
      selectedContact.value = '';
      resetTimeline();
      queuePage.value = 1;
      expandedConversations.value = new Set();
      queuePendingChanges.value = false;
      queueReloadRequested = true;
      messagePage.value = 1;
    }
    if (!open) {
      resetTimeline();
      return;
    }
    if (!previous?.[0]) resetTimeline();
    if (open) {
      nearChatBottom.value = true;
      void loadConversations(false);
      if (serverPaging.value || cursorTimeline.value) void loadTimeline(false);
    }
  },
  { immediate: true },
);

watch(connectionFilter, () => {
  selectedConversationId.value = '';
  selectedConnectionId.value = '';
  selectedContact.value = '';
  queuePage.value = 1;
  expandedConversations.value = new Set();
  queueReloadRequested = true;
  messagePage.value = 1;
  resetTimeline();
  void loadConversations(false);
  if (serverPaging.value || cursorTimeline.value) void loadTimeline(false);
});
watch([directionFilter, sendKindFilter], () => {
  queuePage.value = 1;
  expandedConversations.value = new Set();
  void loadConversations(false, false);
});
watch(() => props.events, () => {
  if (!props.open) return;
  if (serverPaging.value || cursorTimeline.value) void loadTimeline(false);
  void loadConversations(false);
});

async function loadQueuePage(preserve = true) {
  if (!props.open) return;
  const generation = ++conversationRequestGeneration;
  if (!preserve) queueReloadRequested = true;
  conversationsLoading.value = !conversations.value.length;
  conversationError.value = '';
  try {
    const params = {
      provider: props.channel?.provider, channelId: props.channel?.channelId,
      connectionId: connectionFilter.value || undefined, direction: directionFilter.value || undefined,
      sendKind: directionFilter.value === 'OUTBOUND' ? sendKindFilter.value || undefined : undefined,
      page: queuePage.value, pageSize: queuePageSize.value,
    };
    let page: { items: QueueRow[]; lastMessages: ChannelEvent[]; total: number; page: number; pageSize: number };
    if (messageQueue.value) {
      const result = await props.client.channels.messageChannelConversations(params);
      page = { ...result, lastMessages: [...result.items, ...result.references], items: result.items.map(event => {
        const aggregate = result.conversations.find(row => row.connectionId === event.connectionId && row.conversationId === event.conversationId);
        return { ...aggregate, id: event.id, provider: event.provider, channelId: event.channelId,
          connectionId: event.connectionId || '', conversationId: event.conversationId || '', accountId: event.accountId,
          lastEventId: event.id, lastMessageAt: messageTimestamp(event), lastMessagePreview: event.content,
          message: event, aggregate, unreadCount: undefined };
      }) };
    } else page = await props.client.channels.numberedChannelConversations(params);
    if (generation !== conversationRequestGeneration) return;
    const existing = conversations.value;
    const pin = preserve && !queueReloadRequested && existing.length && page.page === queuePage.value;
    const anchor = pin ? queueAnchor() : undefined;
    if (pin) {
      const updates = new Map(page.items.map(row => [row.id, row]));
      queuePendingChanges.value = queuePendingChanges.value || page.items.length !== existing.length
        || page.items.some((row, index) => row.id !== existing[index]?.id);
      conversations.value = existing.map(row => updates.get(row.id) || row);
    } else {
      conversations.value = page.items;
      queuePendingChanges.value = false;
      queueReloadRequested = false;
    }
    queueLastMessages.value = mergeTimelineEvents(queueLastMessages.value, page.lastMessages);
    queueTotal.value = page.total;
    queuePage.value = page.page;
    conversationRefreshKey.value++;
    await nextTick();
    if (generation === conversationRequestGeneration) restoreQueueAnchor(anchor);
  } catch (error: any) {
    if (generation === conversationRequestGeneration) conversationError.value = error?.message || '会话加载失败';
  } finally { if (generation === conversationRequestGeneration) conversationsLoading.value = false; }
}

function queueAnchor() {
  const el = queueViewport.value;
  if (!el) return undefined;
  const row = [...el.querySelectorAll<HTMLElement>('.cmd-conversation')].find(row => row.getBoundingClientRect().bottom > el.getBoundingClientRect().top);
  return row ? { id: row.dataset.conversationId, top: row.getBoundingClientRect().top } : undefined;
}
function restoreQueueAnchor(anchor: ReturnType<typeof queueAnchor>) {
  const el = queueViewport.value;
  if (!el || !anchor) return;
  const row = [...el.querySelectorAll<HTMLElement>('.cmd-conversation')].find(row => row.dataset.conversationId === anchor.id);
  if (row) el.scrollTop += row.getBoundingClientRect().top - anchor.top;
}
function updateQueueOrder() { void loadConversations(false, false); }

function mergeTimelineEvents(existing: ChannelEvent[], incoming: ChannelEvent[]) {
  return [...new Map([...existing, ...incoming].map(event => [event.id, event])).values()];
}

function chatAnchor() {
  const el = chatViewport.value;
  if (!el) return undefined;
  const top = el.getBoundingClientRect().top;
  const message = [...el.querySelectorAll<HTMLElement>('.cmd-msg')]
    .find(node => node.getBoundingClientRect().bottom > top);
  return message ? { id: message.dataset.eventId, top: message.getBoundingClientRect().top } : undefined;
}

function restoreChatAnchor(anchor: ReturnType<typeof chatAnchor>) {
  const el = chatViewport.value;
  if (!el || !anchor) return;
  const message = [...el.querySelectorAll<HTMLElement>('.cmd-msg')].find(node => node.dataset.eventId === anchor.id);
  if (message) el.scrollTop += message.getBoundingClientRect().top - anchor.top;
}

async function loadCursorTimeline(append = false) {
  if (refreshingTimeline || timelineLoadingMore.value || (append && !timelineHasMore.value)) return;
  const generation = ++timelineRequestGeneration;
  const existing = timelineEvents.value;
  const anchor = !nearChatBottom.value ? chatAnchor() : undefined;
  if (append) timelineLoadingMore.value = true;
  else { refreshingTimeline = true; timelineLoading.value = !existing.length; }
  timelineError.value = '';
  const params = {
    provider: props.channel?.provider, channelId: props.channel?.channelId,
    connectionId: selectedConnectionId.value || connectionFilter.value || undefined,
    conversationId: selectedConversationId.value || undefined,
    limit: 20,
  };
  try {
    let page = await props.client.channels.timelineChannelEvents({ ...params,
      cursor: append ? timelineNextCursor.value : undefined });
    if (generation !== timelineRequestGeneration) return;
    let incoming = page.items;
    let references = page.references;
    // Catch up through a burst of new messages until reaching our loaded window.
    const known = new Set(existing.map(event => event.id));
    while (!append && known.size && page.hasMore && page.nextCursor
      && !incoming.some(event => known.has(event.id))) {
      page = await props.client.channels.timelineChannelEvents({ ...params, cursor: page.nextCursor });
      if (generation !== timelineRequestGeneration) return;
      incoming = mergeTimelineEvents(incoming, page.items);
      references = mergeTimelineEvents(references, page.references);
    }
    timelineEvents.value = mergeTimelineEvents(existing, incoming);
    pageReferences.value = mergeTimelineEvents(pageReferences.value, references);
    messageTotal.value = page.total;
    if (append || !existing.length) {
      timelineNextCursor.value = page.nextCursor;
      timelineHasMore.value = page.hasMore;
    }
    await nextTick();
    if (generation === timelineRequestGeneration && !append) restoreChatAnchor(anchor);
  } catch (error: any) {
    if (generation === timelineRequestGeneration) timelineError.value = error?.message || '消息加载失败';
  } finally {
    if (generation === timelineRequestGeneration) {
      timelineLoading.value = false;
      timelineLoadingMore.value = false;
      refreshingTimeline = false;
    }
  }
}

async function loadMessagePage(append = false) {
  if (append && !timelineHasMore.value) return;
  const generation = ++timelineRequestGeneration;
  timelineLoading.value = !timelineEvents.value.length;
  timelineLoadingMore.value = append;
  timelineError.value = '';
  try {
    const page = await props.client.channels.numberedChannelEvents({
      provider: props.channel?.provider, channelId: props.channel?.channelId,
      connectionId: selectedConnectionId.value || connectionFilter.value || undefined,
      conversationId: selectedConversationId.value || undefined,
      page: append ? messagePage.value + 1 : 1, pageSize: messagePageSize.value,
    });
    if (generation !== timelineRequestGeneration) return;
    const hadEvents = timelineEvents.value.length > 0;
    timelineEvents.value = mergeTimelineEvents(timelineEvents.value, page.items);
    pageReferences.value = mergeTimelineEvents(pageReferences.value, page.references);
    messageTotal.value = page.total;
    if (append || !hadEvents) {
      messagePage.value = page.page;
      timelineHasMore.value = page.page * page.pageSize < page.total;
    }
  } catch (error: any) {
    if (generation === timelineRequestGeneration) timelineError.value = error?.message || '消息加载失败';
  } finally { if (generation === timelineRequestGeneration) { timelineLoading.value = false; timelineLoadingMore.value = false; } }
}

function changeQueuePage(page: number) { queuePage.value = page; expandedConversations.value = new Set(); void loadQueuePage(false); }
function changeQueuePageSize(size: number) { queuePageSize.value = size; changeQueuePage(1); }

async function loadConversations(append = false, preserve = true) {
  if (!props.open) return;
  if (queuePaging.value) return loadQueuePage(preserve);
  const api = props.client.channels as any;
  if (typeof api.listChannelConversations !== 'function' || typeof api.getChannelConversationSummary !== 'function') {
    activeView.value = 'messages';
    return;
  }
  if (append && (!conversationHasMore.value || conversationsLoadingMore.value)) return;
  if (append) conversationsLoadingMore.value = true;
  else conversationsLoading.value = !conversations.value.length;
  const requestGeneration = ++conversationRequestGeneration;
  conversationError.value = '';
  try {
    const pagePromise = typeof api.pageChannelConversations === 'function'
      ? api.pageChannelConversations({
        provider: props.channel?.provider,
        channelId: props.channel?.channelId,
        cursor: append ? conversationNextCursor.value : undefined,
        limit: 50,
      })
      : api.listChannelConversations({ limit: 200 }).then((items: ChannelConversation[]) => ({
        items, nextCursor: undefined, hasMore: false,
      }));
    const [page, summary] = await Promise.all([
      pagePromise,
      append ? Promise.resolve(conversationSummary.value) : api.getChannelConversationSummary(),
    ]);
    if (requestGeneration !== conversationRequestGeneration) return;
    if (append) {
      const known = new Set(conversations.value.map((row) => row.id));
      conversations.value = [...conversations.value,
        ...page.items.filter((row: ChannelConversation) => !known.has(row.id))];
    } else {
      if (preserve && conversations.value.length) {
        const updates = new Map<string, ChannelConversation>(page.items.map((row: ChannelConversation) => [row.id, row]));
        queuePendingChanges.value = page.items.some((row: ChannelConversation, index: number) => row.id !== conversations.value[index]?.id);
        conversations.value = conversations.value.map(row => updates.get(row.id) || row);
      } else conversations.value = page.items;
    }
    conversationRefreshKey.value++;
    conversationNextCursor.value = page.nextCursor;
    conversationHasMore.value = page.hasMore === true;
    conversationSummary.value = summary;
  } catch (e: any) {
    if (requestGeneration === conversationRequestGeneration) {
      conversationError.value = e?.message ?? '会话加载失败';
    }
  } finally {
    if (requestGeneration === conversationRequestGeneration) {
      if (append) conversationsLoadingMore.value = false;
      else conversationsLoading.value = false;
    }
  }
}

function loadMoreConversations() {
  void loadConversations(true);
}

function refreshAll() {
  emit('refresh');
  void loadConversations(false);
  if (selectedConversationId.value || serverPaging.value || cursorTimeline.value) void loadTimeline(false);
}

const filteredConversations = computed(() => conversations.value.filter((row) =>
  row.provider === props.channel?.provider && row.channelId === props.channel?.channelId
  && (!connectionFilter.value || row.connectionId === connectionFilter.value)));

const visibleEvents = computed(() => selectedConversationId.value || serverPaging.value || cursorTimeline.value ? timelineEvents.value : props.events);

const filtered = computed(() => {
  const channel = props.channel;
  if (!channel) return [];
  return visibleEvents.value.filter(
    (event) =>
      event.provider === channel.provider &&
      event.channelId === channel.channelId &&
      (!connectionFilter.value || event.connectionId === connectionFilter.value) &&
      (!selectedConversationId.value || event.conversationId === selectedConversationId.value),
  );
});

const referenceEvents = computed(() => [...props.events, ...timelineEvents.value, ...pageReferences.value].filter(event =>
  event.provider === props.channel?.provider && event.channelId === props.channel?.channelId));
const messages = computed(() => chatEntries(filtered.value, referenceEvents.value));

function showTimeDivider(index: number) {
  const current = messageTime(messages.value[index].event);
  const previous = index ? messageTime(messages.value[index - 1].event) : 0;
  return current > 0 && (!previous || current - previous >= 5 * 60_000
    || new Date(current).toDateString() !== new Date(previous).toDateString());
}

function messageStatus(event: ChannelEvent) {
  if (event.direction === 'INTERNAL') return '内部备注';
  if (event.direction === 'OUTBOUND') return outboundStatus(event);
  if (event.status === 'HANDOFF') return '待人工处理';
  if (event.status === 'ERROR' || event.errorMessage) return '处理失败';
  return event.handled ? '已处理' : '已接收';
}

function onChatScroll() {
  const el = chatViewport.value;
  if (!el) return;
  nearChatBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 80;
  if (el.scrollTop <= 32 && !nearChatBottom.value) void loadMoreTimeline();
}

function onChatWheel(event: WheelEvent) {
  if (event.deltaY < 0 && (chatViewport.value?.scrollTop ?? 0) <= 32) void loadMoreTimeline();
}
function onChatMediaLoad() {
  if (nearChatBottom.value && !loadingHistory) {
    const el = chatViewport.value;
    if (el) el.scrollTop = el.scrollHeight;
  }
}

useResizeObserver(chatViewport, () => {
  if (activeView.value === 'messages' && nearChatBottom.value && !loadingHistory) {
    const el = chatViewport.value;
    if (el) el.scrollTop = el.scrollHeight;
  }
});

watch(() => [activeView.value, selectedConversationId.value, messages.value.at(-1)?.event.id] as const,
  async ([view, conversation], previous) => {
    if (view !== 'messages' || loadingHistory) return;
    const changed = !previous || previous[0] !== view || previous[1] !== conversation;
    if (!changed && !nearChatBottom.value) return;
    await nextTick();
    const el = chatViewport.value;
    if (el) el.scrollTop = el.scrollHeight;
    nearChatBottom.value = true;
  }, { flush: 'post' });

function isAgentReply(event: ChannelEvent) {
  return event.senderType === 'AGENT' || event.status === 'AGENT_REPLIED' || event.status === 'AGENT_RETRIED';
}

function outboundStatus(event: ChannelEvent) {
  if (event.status === 'PENDING') return '等待发送';
  if (event.status === 'SENDING') return '正在发送';
  if (event.status === 'SENT') {
    return supportsDeliveryReceipts.value ? '已发送 · 等待送达' : '已发送';
  }
  if (event.status === 'DELIVERED') return '已送达';
  if (event.status === 'FAILED') return `发送失败${event.attempts ? ` · 第 ${event.attempts} 次` : ''}`;
  if (isAgentReply(event)) return 'Agent 已回复';
  return event.status;
}

function newIdempotencyKey() {
  return globalThis.crypto?.randomUUID?.() ?? `reply-${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

async function retryEvent(event: ChannelEvent) {
  await props.client.channels.retryChannelEvent(event.id, props.tenantId);
  emit('eventsChanged');
}

function toggleConversationDetails(id: string) {
  const expanded = new Set(expandedDetails.value);
  if (expanded.has(id)) expanded.delete(id);
  else expanded.add(id);
  expandedDetails.value = expanded;
}

function selectConversation(row: QueueRow) {
  const expanded = new Set(expandedConversations.value);
  if (expanded.has(row.id)) expanded.delete(row.id);
  else expanded.add(row.id);
  expandedConversations.value = expanded;
}

function resetTimeline() {
  timelineRequestGeneration++;
  timelineEvents.value = [];
  pageReferences.value = [];
  refreshingTimeline = false;
  nearChatBottom.value = true;
  timelineNextCursor.value = undefined;
  timelineHasMore.value = false;
  timelineError.value = '';
  timelineLoading.value = false;
  timelineLoadingMore.value = false;
}

async function loadTimeline(append = false) {
  if (!props.open) return;
  if (cursorTimeline.value) return loadCursorTimeline(append);
  if (serverPaging.value) return loadMessagePage(append);
  if (!selectedConversationId.value) return;
  const api = props.client.channels as any;
  if (typeof api.pageChannelEvents !== 'function') return;
  if (append && (!timelineHasMore.value || timelineLoadingMore.value)) return;
  if (append) timelineLoadingMore.value = true;
  else timelineLoading.value = true;
  const requestGeneration = ++timelineRequestGeneration;
  const conversationId = selectedConversationId.value;
  timelineError.value = '';
  try {
    const page = await api.pageChannelEvents({
      connectionId: selectedConnectionId.value || connectionFilter.value || undefined,
      conversationId,
      cursor: append ? timelineNextCursor.value : undefined,
      limit: 50,
    });
    if (requestGeneration !== timelineRequestGeneration || conversationId !== selectedConversationId.value) return;
    if (append) {
      const known = new Set(timelineEvents.value.map((event) => event.id));
      timelineEvents.value = [...timelineEvents.value,
        ...page.items.filter((event: ChannelEvent) => !known.has(event.id))];
    } else {
      timelineEvents.value = page.items;
    }
    timelineNextCursor.value = page.nextCursor;
    timelineHasMore.value = page.hasMore === true;
  } catch (e: any) {
    if (requestGeneration === timelineRequestGeneration) {
      timelineError.value = e?.message ?? '消息时间线加载失败';
    }
  } finally {
    if (requestGeneration === timelineRequestGeneration) {
      if (append) timelineLoadingMore.value = false;
      else timelineLoading.value = false;
    }
  }
}

function clearConversationFilter() {
  selectedConversationId.value = '';
  selectedConnectionId.value = '';
  selectedContact.value = '';
  messagePage.value = 1;
  resetTimeline();
  if (serverPaging.value || cursorTimeline.value) void loadTimeline(false);
}

async function loadMoreTimeline() {
  if (!props.open || activeView.value !== 'messages' || loadingHistory || timelineLoading.value
    || timelineLoadingMore.value || !timelineHasMore.value) return;
  const anchor = chatAnchor();
  const generation = timelineRequestGeneration;
  loadingHistory = true;
  try {
    await loadTimeline(true);
    await nextTick();
    if (timelineRequestGeneration === generation + 1) restoreChatAnchor(anchor);
  } finally { loadingHistory = false; }
}

function managementConversation(row: QueueRow): ChannelConversation | undefined {
  return row.message ? row.aggregate : row as ChannelConversation;
}

async function claimConversation(entry: QueueRow) {
  const row = managementConversation(entry);
  if (!row) return;
  conversationError.value = '';
  try {
    await props.client.channels.claimChannelConversation(row.id, row.lockVersion, row.assignmentGroup);
    await loadConversations(false);
  } catch (e: any) { conversationError.value = e?.message ?? '接管失败，请刷新后重试'; }
}

async function resumeBot(entry: QueueRow) {
  const row = managementConversation(entry);
  if (!row) return;
  conversationError.value = '';
  try {
    await props.client.channels.resumeChannelConversationBot(row.id, row.lockVersion);
    await loadConversations(false);
  } catch (e: any) { conversationError.value = e?.message ?? '恢复机器人失败'; }
}

async function closeConversation(entry: QueueRow) {
  const row = managementConversation(entry);
  if (!row) return;
  conversationError.value = '';
  try {
    await props.client.channels.closeChannelConversation(row.id, row.lockVersion);
    await loadConversations(false);
  } catch (e: any) { conversationError.value = e?.message ?? '关闭会话失败'; }
}

function openNote(entry: QueueRow) {
  const row = managementConversation(entry);
  if (!row) return;
  noteTarget.value = row; noteContent.value = ''; noteOpen.value = true;
}

async function submitNote() {
  if (!noteTarget.value || !noteContent.value.trim()) return;
  noteSaving.value = true; conversationError.value = '';
  try {
    await props.client.channels.addChannelConversationNote(noteTarget.value.id, noteContent.value.trim());
    noteOpen.value = false; noteTarget.value = undefined; emit('eventsChanged');
  } catch (e: any) { conversationError.value = e?.message ?? '内部备注保存失败'; }
  finally { noteSaving.value = false; }
}

function conversationStatus(row: QueueRow) {
  if (row.message) return messageStatus(row.message);
  if (row.status === 'BOT_ACTIVE') {
    const last = lastMessage(row);
    if (last?.direction === 'OUTBOUND') {
      if (last.status === 'FAILED' || last.errorMessage) return '发送失败';
      if (['SENT', 'DELIVERED', 'AGENT_REPLIED'].includes(last.status)) return '已回复';
      return '等待发送';
    }
    return row.agentId ? '机器人接待' : '待处理';
  }
  return ({ BOT_ACTIVE: '机器人接待', WAITING_HUMAN: '待人工', HUMAN_ACTIVE: '人工处理中', CLOSED: '已关闭' } as Record<string, string>)[row.status || ''] ?? row.status;
}

function openHandoff(event: ChannelEvent) {
  handoffTarget.value = event;
  handoffNote.value = '等待客服处理';
  handoffError.value = '';
  assignmentGroup.value = '';
  handoffOpen.value = true;
}

function closeHandoff() {
  if (handoffSaving.value) return;
  handoffOpen.value = false;
  handoffTarget.value = undefined;
}

async function submitHandoff() {
  if (!handoffTarget.value) return;
  handoffSaving.value = true;
  handoffError.value = '';
  try {
    await props.client.channels.handoffChannelEvent(
      handoffTarget.value.id,
      handoffNote.value.trim() || undefined,
      props.tenantId,
      assignmentGroup.value.trim() || undefined,
    );
    handoffOpen.value = false;
    handoffTarget.value = undefined;
    emit('eventsChanged');
    await loadConversations(false);
  } catch (e: any) {
    handoffError.value = e?.message ?? '提交人工接管失败';
  } finally {
    handoffSaving.value = false;
  }
}

function openReply(event: ChannelEvent) {
  replyTarget.value = event;
  replyContent.value = '';
  replyIdempotencyKey.value = newIdempotencyKey();
  replyAttachmentType.value = 'IMAGE';
  replyAttachmentUrl.value = '';
  replyError.value = '';
  replyOpen.value = true;
}

function closeReply() {
  if (replySaving.value) return;
  replyOpen.value = false;
  replyTarget.value = undefined;
}

async function submitReply() {
  if (!replyTarget.value || (!replyContent.value.trim() && !replyAttachmentUrl.value.trim())) return;
  replySaving.value = true;
  replyError.value = '';
  try {
    await props.client.channels.replyChannelEvent(
      replyTarget.value.id,
      {
        content: replyContent.value.trim(),
        messageType: replyAttachmentUrl.value.trim() ? replyAttachmentType.value : 'TEXT',
        attachments: replyAttachmentUrl.value.trim() ? [{
          type: replyAttachmentType.value,
          url: replyAttachmentUrl.value.trim(),
        } satisfies ChannelAttachment] : [],
        idempotencyKey: replyIdempotencyKey.value,
      },
      props.tenantId,
    );
    replyOpen.value = false;
    replyTarget.value = undefined;
    conversationRefreshKey.value++;
    emit('eventsChanged');
    if (selectedConversationId.value || serverPaging.value || cursorTimeline.value) void loadTimeline(false);
  } catch (e: any) {
    replyError.value = e?.message ?? '消息发送失败';
  } finally {
    replySaving.value = false;
  }
}

const formatTime = formatChannelTime;
function lastMessage(row: QueueRow) {
  return row.message || queueLastMessages.value.find(event => event.id === row.lastEventId)
    || props.events.find(event => event.id === row.lastEventId);
}
function accountName(row: QueueRow) {
  return props.connections.find(account => account.id === row.connectionId || account.runtimeAccountId === row.accountId)?.name || '未命名账号';
}
function contactName(row: QueueRow) {
  const last = lastMessage(row);
  if (last?.direction === 'INBOUND' && last.senderId && !['default', 'system'].includes(last.senderId)) return messageName(last);
  if (row.conversationId && !['default', 'system', row.accountId].includes(row.conversationId)) return row.conversationId;
  return last?.replyTargetId && last.replyTargetId !== 'default' ? last.replyTargetId : '外部联系人';
}
function lastDirection(row: QueueRow) {
  const event = lastMessage(row);
  return event ? messageKind(event) : '方向未记录';
}
</script>

<template>
  <ShadcnDrawer :open="open" class="cmd-drawer" width="min(760px, 96vw)" :closable="false"
    :body-style="{ padding: 0, display: 'flex', flexDirection: 'column', minHeight: 0 }"
    @update:open="emit('update:open', $event)">
        <header class="cmd-header">
          <div class="cmd-header-info">
            <ChannelIcon
              class="cmd-icon"
              :platform-id="platformKey"
              :channel-id="channel?.channelId"
              :metadata="channel?.metadata"
              :name="channel?.name"
              :size="40"
              :radius="10"
            />
            <div class="cmd-header-text">
              <b>消息观察 · {{ channel?.name }}</b>
              <small>查看往来消息与回复记录</small>
            </div>
          </div>
          <div class="cmd-tools">
            <AsShadcnSelect v-model="connectionFilter" class="cmd-select">
              <option value="">全部账号</option>
              <option v-for="row in connections" :key="row.id" :value="row.id">
                {{ row.name }}
              </option>
            </AsShadcnSelect>
            <label class="cmd-auto">
              <AsShadcnBoolean
                :checked="autoRefresh"
                type="checkbox"
                @change="
                  emit('update:autoRefresh', ($event.target as HTMLInputElement).checked)
                "
              />
              自动刷新
            </label>
            <Button @click="refreshAll">刷新</Button>
          </div>
          <AsShadcnButton variant="ghost" class="cmd-close" @click="emit('update:open', false)">✕</AsShadcnButton>
        </header>

        <nav class="cmd-view-tabs">
          <AsShadcnButton variant="ghost" :class="{ active: activeView === 'conversations' }" @click="activeView = 'conversations'">会话队列</AsShadcnButton>
          <AsShadcnButton variant="ghost" :class="{ active: activeView === 'messages' }" @click="activeView = 'messages'">消息时间线</AsShadcnButton>
          <span v-if="queuePaging">{{ activeView === 'conversations' ? `${queueTotal} ${messageQueue ? '条消息' : '个会话'}` : `${messageTotal} 条消息` }}</span>
        </nav>

        <div v-if="activeView === 'conversations'" class="cmd-message-filters">
          <div class="cmd-direction-tabs" role="group" aria-label="收发方向">
            <AsShadcnButton v-for="tab in [{ value: '', label: '全部' }, { value: 'INBOUND', label: '接收' }, { value: 'OUTBOUND', label: '发送' }, { value: 'INTERNAL', label: '内部备注' }]" :key="tab.value" variant="ghost" :aria-pressed="directionFilter === tab.value" :class="{ active: directionFilter === tab.value }" @click="directionFilter = tab.value">{{ tab.label }}</AsShadcnButton>
          </div>
          <div v-if="directionFilter === 'OUTBOUND'" class="cmd-send-kind"><AsShadcnSelect v-model="sendKindFilter" aria-label="发送类型">
            <option value="">全部发送</option><option value="DIRECT">直接发送</option><option value="REPLY">回复消息</option>
          </AsShadcnSelect></div>
        </div>
        <div v-if="activeView === 'conversations'" class="cmd-queue-update-bar">
          <small>{{ messageQueue ? '全部消息记录，按时间倒序排列' : '按最近一条消息筛选' }}</small>
          <AsShadcnButton v-if="queuePendingChanges" variant="ghost" class="cmd-op" @click="updateQueueOrder">列表有更新，点击更新排序</AsShadcnButton>
        </div>
        <main v-if="activeView === 'conversations'" ref="queueViewport" class="cmd-main cmd-conversation-list">
          <UiNotice type="error" v-if="conversationError" class="cmd-error">{{ conversationError }}</UiNotice>
          <div v-if="conversationsLoading" class="cmd-empty">正在加载会话…</div>
          <div v-else-if="!filteredConversations.length" class="cmd-empty">{{ messageQueue ? '该通道暂无消息' : '该通道暂无会话' }}</div>
          <article v-for="row in filteredConversations" :key="row.id" :data-conversation-id="row.id" class="cmd-conversation" :class="{ breached: row.slaBreached, 'direction-inbound': lastMessage(row)?.direction === 'INBOUND', 'direction-outbound': lastMessage(row)?.direction === 'OUTBOUND', 'direction-internal': lastMessage(row)?.direction === 'INTERNAL' }">
            <div class="cmd-contact-avatar" aria-hidden="true">{{ avatarInitial(contactName(row)) }}</div>
            <div class="cmd-conversation-content">
              <header>
                <b :title="contactName(row)">{{ contactName(row) }}</b>
                <em :class="`status-${(row.message ? row.message.status : row.status || '').toLowerCase()}`">{{ conversationStatus(row) }}</em>
                <span v-if="row.unreadCount" class="cmd-unread">{{ row.unreadCount }} 未读</span>
                <time>{{ formatTime(row.lastMessageAt) }}</time>
              </header>
              <div class="cmd-queue-preview">
                <span class="cmd-direction-label">{{ lastDirection(row) }}</span>
                <span class="cmd-preview-text">{{ row.lastMessagePreview?.trim() || '[非文本消息]' }}</span>
              </div>
              <footer>
                <div class="cmd-queue-account"><span class="cmd-account-label">{{ accountName(row) }}</span><span v-if="row.slaBreached" class="cmd-sla-warning">处理超时</span></div>
              </footer>
              <CollapsibleSection :open="expandedDetails.has(row.id)" @update:open="toggleConversationDetails(row.id)" title="处理与详情" trigger-class="cmd-toggle-details" class="cmd-details-disclosure">
              <section :id="`conversation-details-${row.id}`" class="cmd-queue-details" aria-label="会话处理与详情">
                <dl>
                  <div v-if="row.message && row.aggregate"><dt>会话状态</dt><dd>{{ ({ BOT_ACTIVE: '机器人接待', WAITING_HUMAN: '待人工', HUMAN_ACTIVE: '人工处理中', CLOSED: '已关闭' })[row.aggregate.status] }}</dd></div>
                  <div v-if="!row.message || row.aggregate"><dt>处理人</dt><dd>{{ row.assigneeName || row.assigneeId || '未分配' }}</dd></div>
                  <div v-if="row.assignmentGroup"><dt>处理组</dt><dd>{{ row.assignmentGroup }}</dd></div>
                  <div class="cmd-conversation-id"><dt>会话标识</dt><dd>{{ row.conversationId || '未记录' }}</dd></div>
                  <div v-if="row.message" class="cmd-conversation-id"><dt>消息标识</dt><dd>{{ row.message.id }}</dd></div>
                </dl>
                <div v-if="managementConversation(row) && row.status !== 'CLOSED'" class="cmd-detail-toolbar" role="group" aria-label="会话处理">
                  <AsShadcnButton variant="outline" size="xs" v-if="row.status === 'WAITING_HUMAN'" class="cmd-card-action is-primary" @click="claimConversation(row)">接管会话</AsShadcnButton>
                  <AsShadcnButton variant="outline" size="xs" v-if="row.agentPaused" class="cmd-card-action" @click="resumeBot(row)">恢复机器人</AsShadcnButton>
                  <AsShadcnButton variant="outline" size="xs" class="cmd-card-action" @click="openNote(row)">内部备注</AsShadcnButton>
                  <AsShadcnButton variant="outline" size="xs" class="cmd-card-action is-danger" @click="closeConversation(row)">关闭会话</AsShadcnButton>
                </div>
              </section>
              </CollapsibleSection>
              <CollapsibleSection :open="expandedConversations.has(row.id)" @update:open="selectConversation(row)" :title="expandedConversations.has(row.id) ? '收起消息' : '查看消息'" trigger-class="cmd-toggle-messages" class="cmd-messages-disclosure">
              <ChannelConversationMessages :conversation="row" :connections="connections" :client="client" :refresh-key="conversationRefreshKey" :reference-events="[...events, ...queueLastMessages]"
                @reply="openReply" @handoff="openHandoff" @retry="retryEvent" />
              </CollapsibleSection>
            </div>
          </article>
          <AsShadcnButton variant="ghost"
            v-if="!queuePaging && conversationHasMore"
            class="cmd-btn cmd-load-more"
            :disabled="conversationsLoadingMore"
            @click="loadMoreConversations"
          >
            {{ conversationsLoadingMore ? '正在加载…' : '加载更多会话' }}
          </AsShadcnButton>
        </main>

        <main v-if="activeView === 'messages'" ref="chatViewport" class="cmd-main cmd-chat" aria-label="消息聊天记录" @scroll.passive="onChatScroll" @wheel.passive="onChatWheel" @load.capture="onChatMediaLoad">
          <AsShadcnButton variant="ghost" v-if="selectedConversationId" class="cmd-clear-filter" @click="clearConversationFilter">返回全部消息</AsShadcnButton>
          <UiNotice type="error" v-if="timelineError" class="cmd-error">{{ timelineError }}</UiNotice>
          <AsShadcnButton variant="ghost"
            v-if="(cursorTimeline || serverPaging || selectedConversationId) && timelineHasMore"
            class="cmd-btn cmd-load-more cmd-load-more-messages"
            :disabled="timelineLoadingMore"
            @click="loadMoreTimeline"
          >{{ timelineLoadingMore ? '正在加载…' : '加载更早消息' }}</AsShadcnButton>
          <div v-if="cursorTimeline && messages.length && !timelineHasMore && !timelineLoading" class="cmd-history-start">已显示全部历史消息</div>
          <div v-if="timelineLoading" class="cmd-empty">正在加载聊天记录…</div>
          <div v-else-if="!messages.length" class="cmd-empty">该通道暂无消息</div>
          <template v-for="(entry, index) in messages" :key="entry.event.id">
            <div v-if="showTimeDivider(index)" class="cmd-time-divider"><time :datetime="messageTimestamp(entry.event)">{{ formatTime(messageTimestamp(entry.event)) }}</time></div>
            <ChannelChatMessage :event="entry.event" :source="entry.source" :connections="connections" :status="messageStatus(entry.event)">
              <template v-if="entry.event.direction === 'INBOUND'" #actions>
                <AsShadcnButton variant="ghost" v-if="entry.event.status === 'ERROR'" class="cmd-op" @click="retryEvent(entry.event)">重试并回送</AsShadcnButton>
                <AsShadcnButton variant="ghost" v-if="entry.event.senderId" class="cmd-op is-reply" @click="openReply(entry.event)">回复</AsShadcnButton>
                <AsShadcnButton variant="ghost" v-if="entry.event.status !== 'HANDOFF'" class="cmd-op" @click="openHandoff(entry.event)">转人工</AsShadcnButton>
              </template>
            </ChannelChatMessage>
          </template>
        </main>
        <ChannelPagination v-if="activeView === 'conversations' && queuePaging" :page="queuePage" :page-size="queuePageSize" :total="queueTotal" :loading="conversationsLoading" @page-change="changeQueuePage" @page-size-change="changeQueuePageSize" />



      <Modal :open="replyOpen" class="cmd-dialog" centered :width="560" :mask-closable="!replySaving" :keyboard="!replySaving" :closable="!replySaving" @cancel="closeReply">
            <template #title>
              <div class="as-modal-heading">
                <div id="reply-title" class="as-modal-title">回复外部用户</div>
                <div class="as-modal-subtitle">通过 {{ channel?.name }} 账号发送给 {{ replyTarget?.senderId }}</div>
              </div>
            </template>
            <main>
              <div v-if="replyTarget?.content" class="cmd-original-message">
                <small>用户消息</small><p>{{ replyTarget.content }}</p>
              </div>
              <label class="cmd-form-field">
                回复内容
                <AsShadcnTextarea v-model="replyContent" rows="5" maxlength="2000" autofocus placeholder="请输入要发送给用户的消息"></AsShadcnTextarea>
                <small>{{ replyContent.length }}/2000 · 提交后先进入可靠发送队列，可查看发送与重试状态。</small>
              </label>
              <div class="cmd-rich-row">
                <label class="cmd-form-field">
                  附件类型
                  <AsShadcnSelect v-model="replyAttachmentType">
                    <option value="IMAGE">图片</option><option value="AUDIO">语音</option>
                    <option value="VIDEO">视频</option><option value="FILE">文件</option>
                  </AsShadcnSelect>
                </label>
                <label class="cmd-form-field is-grow">
                  附件 URL（可选）
                  <AsShadcnInput v-model="replyAttachmentUrl" type="url" maxlength="2048" placeholder="https://…" />
                  <small>由宿主对象存储提供可访问 URL；附件和文字会进入同一可靠发送队列。</small>
                </label>
              </div>
              <UiNotice type="error" v-if="replyError" class="cmd-form-error">{{ replyError }}</UiNotice>
            </main>
            <template #footer>
              <Button :disabled="replySaving" @click="closeReply">取消</Button>
              <Button
                type="primary"
                :loading="replySaving"
                :disabled="!replyContent.trim() && !replyAttachmentUrl.trim()"
                @click="submitReply"
              >
                加入发送队列
              </Button>
            </template>
      </Modal>

      <Modal :open="handoffOpen" class="cmd-dialog" centered :width="560" :mask-closable="!handoffSaving" :keyboard="!handoffSaving" :closable="!handoffSaving" @cancel="closeHandoff">
            <template #title>
              <div class="as-modal-heading">
                <div id="handoff-title" class="as-modal-title">转人工处理</div>
                <div class="as-modal-subtitle">{{ handoffTarget?.ownerId || handoffTarget?.accountId }} · {{ channel?.name }}</div>
              </div>
            </template>
            <main>
              <UiNotice type="info" class="cmd-handoff-notice">
                该操作只将消息标记为待人工处理并记录备注，不会发送消息。如需回复用户，请使用“回复消息”。
              </UiNotice>
              <label class="cmd-form-field">
                接管备注
                <AsShadcnTextarea v-model="handoffNote" rows="4" placeholder="例如：已转交客服组，预计 10 分钟内处理"></AsShadcnTextarea>
                <small>可填写处理人、处理原因或后续安排。</small>
              </label>
              <label class="cmd-form-field">
                处理组（可选）
                <AsShadcnInput v-model="assignmentGroup" maxlength="128" placeholder="例如：售后支持组" />
              </label>
              <UiNotice type="error" v-if="handoffError" class="cmd-form-error">{{ handoffError }}</UiNotice>
            </main>
            <template #footer>
              <Button :disabled="handoffSaving" @click="closeHandoff">取消</Button>
              <Button
                type="primary"
                :loading="handoffSaving"
                @click="submitHandoff"
              >
                确认转人工
              </Button>
            </template>
      </Modal>

      <Modal v-model:open="noteOpen" class="cmd-dialog" centered :width="560" :mask-closable="!noteSaving" :keyboard="!noteSaving" :closable="!noteSaving">
            <template #title>
              <div class="as-modal-heading">
                <div class="as-modal-title">添加内部备注</div>
                <div class="as-modal-subtitle">仅企业内部可见，不会发送给外部用户</div>
              </div>
            </template>
            <main><label class="cmd-form-field">备注内容<AsShadcnTextarea v-model="noteContent" rows="5" maxlength="2000" placeholder="记录处理过程、判断或交接信息"></AsShadcnTextarea></label></main>
            <template #footer><Button :disabled="noteSaving" @click="noteOpen = false">取消</Button><Button type="primary" :loading="noteSaving" :disabled="!noteContent.trim()" @click="submitNote">保存内部备注</Button></template>
      </Modal>
  </ShadcnDrawer>
</template>

<style scoped>
/* -------- 遮罩与左侧宽抽屉容器 -------- */
.cmd-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.35);
  z-index: 1100;
}
.cmd-drawer {
  color: var(--as-text);
  position: absolute;
  left: 0;
  top: 0;
  width: min(760px, 96vw);
  height: 100%;
  display: grid;
  grid-template-rows: auto auto 1fr;
  background: var(--as-bg-layout, #f9fafb);
  box-shadow: 6px 0 22px rgba(15, 23, 42, 0.14);
}


/* 进出场动画（从左滑入） */
.cmd-enter-active,
.cmd-leave-active {
  transition: opacity 0.18s ease;
}
.cmd-enter-active .cmd-drawer,
.cmd-leave-active .cmd-drawer {
  transition: transform 0.18s ease;
}
.cmd-enter-from,
.cmd-leave-to {
  opacity: 0;
}
.cmd-enter-from .cmd-drawer,
.cmd-leave-to .cmd-drawer {
  transform: translateX(-48px);
}

/* -------- 头部 -------- */
.cmd-header {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding: 14px 20px;
  background: var(--as-bg, #fff);
  border-bottom: 1px solid var(--as-border, #e5e7eb);
}
.cmd-header-info {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  margin-right: auto;
}
.cmd-icon {
  flex-shrink: 0;
}
.cmd-header-text {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.cmd-header-text b {
  font-size: 15px;
  color: var(--as-text, #111827);
}
.cmd-header-text small {
  font-size: 12px;
  color: var(--as-text-secondary, #9ca3af);
}
.cmd-tools {
  display: flex;
  align-items: center;
  gap: 10px;
}
.cmd-select {
  padding: 7px 10px;
  font-size: 13px;
  border: 1px solid var(--as-border, #d1d5db);
  border-radius: 7px;
  background: var(--as-bg, #fff);
  color: var(--as-text, #111827);
  cursor: pointer;
}
.cmd-auto {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--as-text-secondary, #6b7280);
  white-space: nowrap;
}
.cmd-auto input {
  accent-color: var(--as-primary, var(--primary));
}
.cmd-close {
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 0;
  background: none;
  font-size: 14px;
  color: var(--as-text-secondary, #9ca3af);
  border-radius: 6px;
  cursor: pointer;
  transition:
    background 0.15s ease,
    color 0.15s ease;
}
.cmd-close:hover {
  background: var(--as-bg-layout, #f3f4f6);
  color: var(--as-text, #111827);
}






/* -------- 主体 -------- */
.cmd-main {
  padding: 18px 20px;
  overflow: auto;
  display: grid;
  align-content: start;
  gap: 12px;
}
.cmd-empty {
  padding: 48px 0;
  text-align: center;
  font-size: 13px;
  color: var(--as-text-secondary, #9ca3af);
}

/* Follow the host's technology-blue surfaces and theme tokens. */
.cmd-chat {
  font-family: var(--as-font-family);
  --chat-inbound: var(--as-bg, #0b2439);
  --chat-outbound: color-mix(in srgb, var(--as-success, #21a675) 22%, var(--as-bg));
  --chat-text: var(--as-text);
  --chat-outbound-text: var(--as-text);
  --chat-bubble-border: color-mix(in srgb, var(--as-primary) 24%, var(--as-border));
  --chat-outbound-border: color-mix(in srgb, var(--as-success) 45%, var(--as-border));
  --chat-note: color-mix(in srgb, var(--as-warning) 12%, var(--as-bg));
  flex: 1;
  min-height: 0;
  background: var(--as-bg-layout, #04111f);
  gap: 22px;
  padding: 24px;
  overscroll-behavior: contain;
  overflow-anchor: none;
}
.cmd-history-start { justify-self: center; color: var(--as-text-secondary); font-size: 11px; }
.cmd-time-divider { justify-self: center; color: var(--as-text-secondary, #7d8580); font-size: 11px; line-height: 1.5; padding-block: 3px; }
.cmd-clear-filter, .cmd-load-more-messages { justify-self: center; }
.cmd-header, .cmd-view-tabs { flex-shrink: 0; }
@media (max-width: 480px) {
  .cmd-chat { padding: 18px 14px; gap: 20px; }
  .cmd-header { padding: 12px 14px; gap: 10px; }
  .cmd-tools { flex-wrap: wrap; gap: 8px; }
  .cmd-view-tabs { padding: 9px 14px; flex-wrap: wrap; }
  .cmd-view-tabs span { margin-left: 0; font-size: 11px; }
}
.cmd-op {
  border: 0;
  background: none;
  padding: 0;
  font-size: 12px;
  height: auto;
  min-height: 0;
  line-height: 1.5;
  color: var(--as-primary, #4f46e5);
  cursor: pointer;
}
.cmd-op:hover {
  text-decoration: underline;
}
.cmd-op.is-reply { font-weight: 600; color: var(--as-success, #047857); }

.cmd-error { font-size: 12px; color: var(--as-danger, #b91c1c); }

/* -------- 按钮 -------- */
.cmd-dialog-mask {
  position: fixed;
  inset: 0;
  z-index: 1250;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgba(15, 23, 42, 0.5);
}
.cmd-dialog {
  width: min(520px, 96vw);
  overflow: hidden;
  background: var(--as-bg, #fff);
  border-radius: 14px;
  box-shadow: 0 24px 70px rgba(15, 23, 42, 0.28);
}
.cmd-dialog > header,
.cmd-dialog > header { border-bottom: 1px solid var(--as-border, #e5e7eb); }
.cmd-dialog main { display: grid; gap: 16px; }
.cmd-handoff-notice {
  padding: 11px 13px;
  color: var(--as-text, #92400e);
  background: color-mix(in srgb, var(--as-warning, #f59e0b) 10%, var(--as-bg, #fff));
  border: 1px solid color-mix(in srgb, var(--as-warning) 35%, var(--as-border-secondary));
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.6;
}
.cmd-original-message {
  padding: 11px 13px;
  color: var(--as-text, #374151);
  background: var(--as-bg-layout, #f9fafb);
  border: 1px solid var(--as-border, #e5e7eb);
  border-radius: 8px;
}
.cmd-original-message small { color: var(--as-text-secondary, #9ca3af); font-size: 11px; }
.cmd-original-message p { margin: 5px 0 0; font-size: 13px; white-space: pre-wrap; word-break: break-word; }
.cmd-form-field { display: grid; gap: 7px; color: var(--as-text, #374151); font-size: 13px; font-weight: 500; }
.cmd-form-field textarea {
  box-sizing: border-box;
  width: 100%;
  resize: vertical;
  padding: 10px 12px;
  color: var(--as-text, #111827);
  background: var(--as-bg, #fff);
  border: 1px solid var(--as-border, #d1d5db);
  border-radius: 8px;
  font: inherit;
  line-height: 1.5;
}
.cmd-form-field textarea:focus {
  outline: none;
  border-color: var(--as-primary, var(--primary));
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--as-primary) 14%, transparent);
}
.cmd-form-field small { color: var(--as-text-secondary, #9ca3af); font-size: 11px; font-weight: 400; }
.cmd-form-error { color: var(--as-danger, #b91c1c); font-size: 12px; }





.cmd-btn {
  padding: 6px 12px;
  font-size: 12px;
  font-weight: 500;
  color: var(--as-text, #374151);
  background: var(--as-bg, #fff);
  border: 1px solid var(--as-border, #d1d5db);
  border-radius: 6px;
  cursor: pointer;
  transition:
    background 0.15s ease,
    border-color 0.15s ease;
}
.cmd-btn.is-primary { color: var(--primary-foreground); background: var(--as-primary, var(--primary)); border-color: var(--as-primary, var(--primary)); }
.cmd-btn.is-primary:hover { background: var(--as-primary-hover, var(--primary)); }
.cmd-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.cmd-btn:hover {
  background: var(--as-bg-layout, #f3f4f6);
}
.cmd-view-tabs { display: flex; align-items: center; gap: 8px; padding: 9px 20px; background: var(--as-bg, #fff); border-bottom: 1px solid var(--as-border, #e5e7eb); }
.cmd-view-tabs button { padding: 6px 10px; color: var(--as-text-secondary, #6b7280); background: transparent; border: 0; border-radius: 6px; cursor: pointer; }
.cmd-view-tabs button.active { color: var(--as-primary, var(--primary)); background: color-mix(in srgb, var(--as-primary, #1677ff) 10%, var(--as-bg, #fff)); font-weight: 600; }
.cmd-view-tabs span { margin-left: auto; color: var(--as-text-secondary, #6b7280); font-size: 12px; }
.cmd-conversation-list { scrollbar-gutter: stable; overflow-anchor: none; background: var(--as-bg); color: var(--as-text); font-family: var(--as-font-family); flex: 1; min-height: 0; display: grid; align-content: start; gap: 0; padding: 0 16px; }
.cmd-conversation {
  --queue-accent: var(--as-text-secondary);
  position: relative; display: flex; gap: 10px; padding: 12px 0 12px 13px; min-width: 0;
  border-bottom: 1px solid color-mix(in srgb, var(--queue-accent) 20%, var(--as-border));
}
.cmd-conversation.direction-inbound { --queue-accent: var(--as-primary); }
.cmd-conversation.direction-outbound { --queue-accent: var(--as-success); }
.cmd-conversation.direction-internal { --queue-accent: var(--as-warning); }
.cmd-conversation::before { content: ''; position: absolute; left: 0; top: 12px; bottom: 12px; width: 3px; border-radius: 3px; background: var(--queue-accent); opacity: .85; pointer-events: none; }
.cmd-conversation:hover { background: color-mix(in srgb, var(--queue-accent) 3%, transparent); }
.cmd-contact-avatar { flex: 0 0 34px; width: 34px; height: 34px; display: grid; place-items: center; color: var(--queue-accent); background: color-mix(in srgb, var(--queue-accent) 10%, var(--as-bg)); border-radius: 6px; font-size: 15px; font-weight: 600; }
.cmd-conversation-content { flex: 1; min-width: 0; }
.cmd-conversation-content > header { line-height: 1.4; display: grid; grid-template-columns: minmax(0, 1fr) auto auto auto; align-items: center; gap: 6px; }
.cmd-conversation-content > header b { font-size: 13px; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cmd-conversation-content time { margin-left: auto; color: var(--as-text-secondary); font-size: 11px; white-space: nowrap; font-variant-numeric: tabular-nums; }
.cmd-conversation-content em { padding: 1px 5px; border-radius: 3px; font-size: 10px; font-style: normal; color: var(--as-text-secondary); background: var(--as-bg-layout); }
.cmd-conversation-content em.status-waiting_human, .cmd-sla-warning { color: var(--as-warning, #b45309); }
.cmd-conversation-content em.status-human_active { color: var(--as-success); }
.cmd-unread { font-size: 10px; color: var(--as-danger); }
.cmd-queue-preview { line-height: 1.5; display: flex; align-items: baseline; gap: 7px; margin-top: 6px; min-width: 0; }
.cmd-direction-label { flex-shrink: 0; display: inline-flex; align-items: center; padding: 1px 5px; border-radius: 3px; color: var(--queue-accent); background: color-mix(in srgb, var(--queue-accent) 9%, transparent); font-size: 11px; line-height: 1.5; }
.cmd-preview-text { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12px; color: var(--as-text); }
.cmd-conversation-content > footer { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px 12px; margin-top: 9px; font-size: 11px; color: var(--as-text-secondary); }
.cmd-queue-account { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; min-width: 0; }
.cmd-account-label { overflow-wrap: anywhere; }
.cmd-card-toolbar, .cmd-detail-toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.cmd-card-action { height: 28px; min-height: 28px; padding: 0 10px; border: 1px solid var(--as-border); border-radius: 5px; background: var(--as-bg); color: var(--as-text-secondary); font-size: 12px; font-weight: 500; box-shadow: none; line-height: 1; }
.cmd-card-action:hover { color: var(--as-primary); border-color: color-mix(in srgb, var(--as-primary) 55%, var(--as-border)); background: color-mix(in srgb, var(--as-primary) 8%, var(--as-bg)); }
.cmd-card-action.is-selected, .cmd-card-action.is-primary { color: var(--as-primary); border-color: color-mix(in srgb, var(--as-primary) 40%, var(--as-border)); background: color-mix(in srgb, var(--as-primary) 10%, var(--as-bg)); }
.cmd-card-action.is-danger { margin-left: auto; color: var(--as-danger); border-color: color-mix(in srgb, var(--as-danger) 30%, var(--as-border)); }
.cmd-card-action.is-danger:hover { border-color: var(--as-danger); background: color-mix(in srgb, var(--as-danger) 10%, var(--as-bg)); }
.cmd-action-chevron { width: 10px; font-size: 14px; }
.cmd-queue-details { margin-top: 10px; padding: 12px; background: var(--as-bg-layout); border: 1px solid var(--as-border); border-radius: 6px; }
.cmd-queue-details dl { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 16px; margin: 0; font-size: 11px; line-height: 1.6; }
.cmd-queue-details dl > div { display: grid; grid-template-columns: 56px minmax(0, 1fr); }
.cmd-queue-details dt { color: var(--as-text-secondary); }
.cmd-queue-details dd { margin: 0; color: var(--as-text); overflow-wrap: anywhere; }
.cmd-conversation-id { grid-column: 1 / -1; }
.cmd-detail-toolbar { margin-top: 12px; padding-top: 10px; border-top: 1px solid var(--as-border); }
.cmd-message-filters { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: center; padding: 8px 16px; border-bottom: 1px solid var(--as-border); background: var(--as-bg); flex-shrink: 0; }
.cmd-direction-tabs { display: flex; gap: 4px; }
.cmd-direction-tabs button { height: 28px; padding: 4px 9px; font-size: 12px; }
.cmd-direction-tabs button.active { color: var(--as-primary); background: color-mix(in srgb, var(--as-primary) 10%, transparent); }
.cmd-send-kind { width: 120px; flex: 0 0 120px; }
.cmd-send-kind :deep(button) { height: 28px; font-size: 12px; }
.cmd-message-filters > small { margin-left: auto; color: var(--as-text-secondary); font-size: 11px; }
.cmd-queue-update-bar { display: flex; justify-content: space-between; align-items: center; gap: 8px; height: 28px; flex: 0 0 28px; padding: 0 16px; border-bottom: 1px solid var(--as-border); color: var(--as-text-secondary); background: var(--as-bg); }
.cmd-queue-update-bar small { font-size: 11px; }
.cmd-queue-update-bar button { font-size: 11px; white-space: nowrap; }
.cmd-current-contact { color: var(--as-text-secondary); font-size: 12px; overflow-wrap: anywhere; }
@media (max-width: 480px) {
  .cmd-conversation-content > header { grid-template-columns: minmax(0, 1fr) auto auto; }
  .cmd-conversation-content > header time { grid-column: 1 / -1; margin: 0; }
  .cmd-message-filters { padding-inline: 12px; }
  .cmd-conversation-content > footer { align-items: flex-start; }
  .cmd-card-toolbar { width: 100%; }
  .cmd-card-toolbar > button { flex: 1; }
  .cmd-queue-details { padding: 10px; }
  .cmd-queue-details dl { grid-template-columns: minmax(0, 1fr); }
  .cmd-detail-toolbar > button { flex: 1 0 auto; }
}
.cmd-clear-filter { margin-bottom: 10px; padding: 5px 9px; color: var(--as-primary, #4338ca); background: color-mix(in srgb, var(--as-primary, #1677ff) 10%, var(--as-bg, #fff)); border: 0; border-radius: 6px; cursor: pointer; }
.cmd-form-field input { padding: 9px 11px; color: var(--as-text, #111827); background: var(--as-bg, #fff); border: 1px solid var(--as-border, #d1d5db); border-radius: 8px; font: inherit; }
.cmd-form-field select { padding: 9px 11px; color: var(--as-text, #111827); background: var(--as-bg, #fff); border: 1px solid var(--as-border, #d1d5db); border-radius: 8px; font: inherit; }
.cmd-rich-row { display: flex; align-items: start; gap: 12px; }
.cmd-rich-row .is-grow { flex: 1; }






.cmd-form-field :is(input, textarea)::placeholder { color: var(--as-text-placeholder, #9ca3af); }
.cmd-form-field :is(input, select):focus-visible,
.cmd-view-tabs button:focus-visible,
.cmd-btn:focus-visible,
.cmd-op:focus-visible {
  outline: 2px solid var(--as-primary);
  outline-offset: 2px;
}
.cmd-details-disclosure, .cmd-messages-disclosure { margin-top: 8px; width: 100%; }
.cmd-queue-details { margin:0; padding:0; border:0; }
</style>
